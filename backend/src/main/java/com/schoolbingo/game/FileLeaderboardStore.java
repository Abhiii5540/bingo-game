package com.schoolbingo.game;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.schoolbingo.game.LeaderboardService.Entry;
import com.schoolbingo.game.LeaderboardService.Result;
import com.schoolbingo.game.LeaderboardService.Winner;

final class FileLeaderboardStore implements LeaderboardService.Store {
    private static final Comparator<Map.Entry<UUID, Score>> SCORE_ORDER = Comparator
            .<Map.Entry<UUID, Score>>comparingLong(entry -> entry.getValue().points()).reversed()
            .thenComparing(entry -> entry.getValue().name().toLowerCase(Locale.ROOT))
            .thenComparing(entry -> entry.getValue().name())
            .thenComparing(Map.Entry::getKey);

    private final ObjectMapper mapper;
    private final Path path;

    FileLeaderboardStore(ObjectMapper mapper, Path path) {
        this.mapper = mapper;
        this.path = path.toAbsolutePath().normalize();
    }

    @Override
    public synchronized void record(Result result) throws IOException {
        State state = read();
        if (!state.recordedMatches().add(result.matchId())) {
            return;
        }
        for (Winner winner : result.winners()) {
            state.scores().merge(
                    winner.playerKey(), new Score(winner.name(), 1, result.completedAt()), Score::addWin);
        }

        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), ".leaderboard-", ".tmp");
        try {
            mapper.writeValue(temporary.toFile(), state);
            try (FileChannel data = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                data.force(true);
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @Override
    public synchronized List<Entry> entries(int limit) throws IOException {
        return read().scores().entrySet().stream()
                .sorted(SCORE_ORDER)
                .limit(limit)
                .map(entry -> new Entry(entry.getValue().name(), entry.getValue().points()))
                .toList();
    }

    private State read() throws IOException {
        try (var data = Files.newInputStream(path)) {
            return mapper.readValue(data, State.class);
        } catch (NoSuchFileException error) {
            return new State(new HashMap<>(), new HashSet<>());
        }
    }

    private record State(Map<UUID, Score> scores, Set<UUID> recordedMatches) {}

    private record Score(String name, long points, long updatedAt) {
        private Score addWin(Score latestWin) {
            if (latestWin.updatedAt() >= updatedAt) {
                return new Score(latestWin.name(), points + latestWin.points(), latestWin.updatedAt());
            }
            return new Score(name, points + latestWin.points(), updatedAt);
        }
    }
}
