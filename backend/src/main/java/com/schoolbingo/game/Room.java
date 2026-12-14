package com.schoolbingo.game;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.schoolbingo.game.RoomSnapshot.FinishReason;
import com.schoolbingo.game.RoomSnapshot.Phase;
import com.schoolbingo.game.RoomSnapshot.PlayerSummary;
import com.schoolbingo.game.RoomSnapshot.YourBoard;

final class Room {
    private static final int MIN_PLAYERS = 2;
    private static final int MAX_PLAYERS = 8;
    private static final int LINES_TO_WIN = 5;

    private final String code;
    private final SequencedMap<String, Player> players = new LinkedHashMap<>();
    private final Player computer;
    private final List<Integer> calledNumbers = new ArrayList<>();
    private final boolean[] called = new boolean[BingoBoard.CELL_COUNT + 1];
    private Phase phase = Phase.LOBBY;
    private List<String> winnerIds = List.of();
    private FinishReason finishReason;
    private int currentPlayerIndex;
    private long revision;
    private boolean closed;

    Room(String code, boolean solo) {
        this.code = code;
        computer = solo ? new Player("Computer") : null;
        if (computer != null) {
            computer.board = BingoBoard.shuffled();
            computer.ready = true;
        }
    }

    synchronized RoomSnapshot join(String token, String name) {
        if (closed) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This room could not be found.");
        }
        if (computer != null && !players.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This room is for a solo game.");
        }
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

    synchronized LeaveResult leave(String token) {
        Player player = requireMember(token);
        if (phase == Phase.FINISHED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This game has already finished.");
        }
        int leavingIndex = turnOrder().indexOf(player);
        players.remove(token);
        if (players.isEmpty()) {
            closed = true;
        } else if (phase == Phase.LOBBY) {
            startIfReady();
        } else if (players.size() == 1) {
            finish(FinishReason.FORFEIT, List.of(players.firstEntry().getValue().id));
        } else if (leavingIndex < currentPlayerIndex) {
            currentPlayerIndex--;
        } else if (leavingIndex == currentPlayerIndex) {
            currentPlayerIndex %= players.size();
        }
        return new LeaveResult(++revision, closed);
    }

    synchronized RoomSnapshot call(String token, Integer number) {
        Player player = requireMember(token);
        if (phase != Phase.PLAYING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "There is no game in progress.");
        }
        List<Player> turnOrder = turnOrder();
        if (player != turnOrder.get(currentPlayerIndex)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Wait for your turn.");
        }
        if (number == null || number < 1 || number > BingoBoard.CELL_COUNT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a number from 1 to 25.");
        }
        if (called[number]) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That number has already been called.");
        }

        play(number, turnOrder);
        return snapshotFor(player);
    }

    synchronized Long callComputer(long expectedRevision) {
        if (closed || phase != Phase.PLAYING || revision != expectedRevision || computer == null) {
            return null;
        }
        List<Player> turnOrder = turnOrder();
        if (turnOrder.get(currentPlayerIndex) != computer) {
            return null;
        }
        play(chooseComputerCall(), turnOrder);
        return revision;
    }

    private int chooseComputerCall() {
        int bestNumber = 0;
        int bestLines = -1;
        // The shuffled order breaks ties without looking at anyone else's board.
        for (int number : computer.board) {
            if (called[number]) {
                continue;
            }
            called[number] = true;
            int lines = BingoBoard.countLines(computer.board, called);
            called[number] = false;
            if (lines > bestLines) {
                bestNumber = number;
                bestLines = lines;
            }
        }
        return bestNumber;
    }

    private void play(int number, List<Player> turnOrder) {
        called[number] = true;
        calledNumbers.add(number);
        for (Player participant : turnOrder) {
            participant.completedLines = BingoBoard.countLines(participant.board, called);
        }
        List<String> winners = turnOrder.stream()
                .filter(participant -> participant.completedLines >= LINES_TO_WIN)
                .map(participant -> participant.id)
                .toList();
        if (winners.isEmpty()) {
            currentPlayerIndex = (currentPlayerIndex + 1) % turnOrder.size();
        } else {
            finish(FinishReason.BINGO, winners);
        }
        revision++;
    }

    private void finish(FinishReason reason, List<String> winners) {
        phase = Phase.FINISHED;
        finishReason = reason;
        winnerIds = winners;
    }

    private List<Player> turnOrder() {
        List<Player> order = new ArrayList<>(players.values());
        if (computer != null) {
            order.add(computer);
        }
        return order;
    }

    private void startIfReady() {
        List<Player> turnOrder = turnOrder();
        if (turnOrder.size() >= MIN_PLAYERS && turnOrder.stream().allMatch(player -> player.ready)) {
            phase = Phase.PLAYING;
            currentPlayerIndex = computer == null ? ThreadLocalRandom.current().nextInt(turnOrder.size()) : 0;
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
        List<PlayerSummary> summaries = turnOrder().stream()
                .map(participant -> new PlayerSummary(
                        participant.id, participant.name, participant.ready, participant.completedLines,
                        participant == computer))
                .toList();
        String currentPlayerId = phase == Phase.PLAYING ? summaries.get(currentPlayerIndex).id() : null;
        return new RoomSnapshot(
                code, revision, phase, computer != null, summaries, new YourBoard(player.id, player.board),
                currentPlayerId, List.copyOf(calledNumbers), winnerIds, finishReason);
    }

    record LeaveResult(long revision, boolean closed) {}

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
