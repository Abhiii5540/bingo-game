package com.schoolbingo.game;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class LeaderboardService {
    private static final Logger LOGGER = LoggerFactory.getLogger(LeaderboardService.class);
    private static final int SCORE_LIMIT = 100;
    private static final int MAX_RETRY_SECONDS = 30;

    private final Store store;
    private final ScheduledThreadPoolExecutor writer = new ScheduledThreadPoolExecutor(1);

    LeaderboardService(
            ObjectMapper mapper,
            @Value("${BINGO_LEADERBOARD_DATABASE_URL:}") String databaseUrl,
            @Value("${BINGO_LEADERBOARD_FILE:data/leaderboard.json}") String file) {
        store = databaseUrl.isBlank()
                ? new FileLeaderboardStore(mapper, Path.of(file))
                : new PostgresLeaderboardStore(databaseUrl.strip());
        writer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        writer.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
    }

    void recordResult(UUID matchId, List<Winner> winners) {
        TreeMap<UUID, Winner> rankedWinners = new TreeMap<>();
        for (Winner winner : winners) {
            if (winner.playerKey() != null) {
                rankedWinners.putIfAbsent(winner.playerKey(), winner);
            }
        }
        if (!rankedWinners.isEmpty()) {
            Result result = new Result(matchId, System.currentTimeMillis(), List.copyOf(rankedWinners.values()));
            writer.execute(() -> save(result, 1));
        }
    }

    List<Entry> entries() {
        try {
            return store.entries(SCORE_LIMIT);
        } catch (IOException | SQLException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The leaderboard is temporarily unavailable.");
        }
    }

    private void save(Result result, int retrySeconds) {
        try {
            store.record(result);
        } catch (IOException | SQLException error) {
            if (!writer.isShutdown()) {
                if (retrySeconds == 1) {
                    LOGGER.warn("Could not save a Bingo score. The leaderboard will retry.");
                }
                int nextDelay = Math.min(retrySeconds * 2, MAX_RETRY_SECONDS);
                writer.schedule(() -> save(result, nextDelay), retrySeconds, TimeUnit.SECONDS);
            }
        }
    }

    @PreDestroy
    void stopWriter() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                writer.shutdownNow();
            }
        } catch (InterruptedException error) {
            writer.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    interface Store {
        void record(Result result) throws IOException, SQLException;

        List<Entry> entries(int limit) throws IOException, SQLException;
    }

    record Winner(UUID playerKey, String name) {}

    record Entry(String name, long points) {}

    record Result(UUID matchId, long completedAt, List<Winner> winners) {}
}
