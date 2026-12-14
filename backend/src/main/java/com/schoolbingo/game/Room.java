package com.schoolbingo.game;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.schoolbingo.game.RoomSnapshot.Phase;
import com.schoolbingo.game.RoomSnapshot.PlayerSummary;
import com.schoolbingo.game.RoomSnapshot.YourBoard;

final class Room {
    private static final int MIN_PLAYERS = 2;
    private static final int MAX_PLAYERS = 8;
    private static final int LINES_TO_WIN = 5;

    private final String code;
    private final Map<String, Player> players = new LinkedHashMap<>();
    private final List<Integer> calledNumbers = new ArrayList<>();
    private final boolean[] called = new boolean[BingoBoard.CELL_COUNT + 1];
    private Phase phase = Phase.LOBBY;
    private List<String> winnerIds = List.of();
    private int currentPlayerIndex;
    private long revision;

    Room(String code) {
        this.code = code;
    }

    synchronized RoomSnapshot join(String token, String name) {
        requireLobby("This game has already started.");
        if (players.size() >= MAX_PLAYERS) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This room is full.");
        }
        Player player = new Player(name);
        players.put(token, player);
        revision++;
        return snapshotFor(player);
    }

    synchronized RoomSnapshot snapshot(String token) {
        return snapshotFor(requireMember(token));
    }

    synchronized void requireMembership(String token) {
        requireMember(token);
    }

    synchronized RoomSnapshot ready(String token, Boolean ready, List<Integer> board) {
        Player player = requireMember(token);
        requireLobby("The game has already started.");
        if (ready == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Set a ready status.");
        }
        if (ready) {
            player.board = BingoBoard.validate(board);
        }
        player.ready = ready;
        startIfReady();
        revision++;
        return snapshotFor(player);
    }

    synchronized long leave(String token) {
        requireMember(token);
        requireLobby("This game has already started.");
        players.remove(token);
        startIfReady();
        return ++revision;
    }

    synchronized RoomSnapshot call(String token, Integer number) {
        Player player = requireMember(token);
        if (phase != Phase.PLAYING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "There is no game in progress.");
        }
        List<Player> turnOrder = new ArrayList<>(players.values());
        if (player != turnOrder.get(currentPlayerIndex)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Wait for your turn.");
        }
        if (number == null || number < 1 || number > BingoBoard.CELL_COUNT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a number from 1 to 25.");
        }
        if (called[number]) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That number has already been called.");
        }

        called[number] = true;
        calledNumbers.add(number);
        for (Player participant : turnOrder) {
            participant.completedLines = BingoBoard.countLines(participant.board, called);
        }
        winnerIds = turnOrder.stream()
                .filter(participant -> participant.completedLines >= LINES_TO_WIN)
                .map(participant -> participant.id)
                .toList();
        if (winnerIds.isEmpty()) {
            currentPlayerIndex = (currentPlayerIndex + 1) % players.size();
        } else {
            phase = Phase.FINISHED;
        }
        revision++;
        return snapshotFor(player);
    }

    private void startIfReady() {
        if (players.size() >= MIN_PLAYERS && players.values().stream().allMatch(player -> player.ready)) {
            phase = Phase.PLAYING;
            currentPlayerIndex = ThreadLocalRandom.current().nextInt(players.size());
        }
    }

    private void requireLobby(String message) {
        if (phase != Phase.LOBBY) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, message);
        }
    }

    private Player requireMember(String token) {
        Player player = players.get(token);
        if (player == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Join this room to continue.");
        }
        return player;
    }

    private RoomSnapshot snapshotFor(Player player) {
        List<PlayerSummary> summaries = players.values().stream()
                .map(participant -> new PlayerSummary(
                        participant.id, participant.name, participant.ready, participant.completedLines))
                .toList();
        String currentPlayerId = phase == Phase.PLAYING ? summaries.get(currentPlayerIndex).id() : null;
        return new RoomSnapshot(
                code, revision, phase, summaries, new YourBoard(player.id, player.board),
                currentPlayerId, List.copyOf(calledNumbers), winnerIds);
    }

    private static final class Player {
        final String id = UUID.randomUUID().toString();
        final String name;
        List<Integer> board = List.of();
        boolean ready;
        int completedLines;

        Player(String name) {
            this.name = name;
        }
    }
}
