package com.schoolbingo.game;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.schoolbingo.game.LeaderboardService.Winner;
import com.schoolbingo.game.RoomSnapshot.Difficulty;
import com.schoolbingo.game.RoomSnapshot.FinishReason;
import com.schoolbingo.game.RoomSnapshot.Phase;
import com.schoolbingo.game.RoomSnapshot.PlayerSummary;
import com.schoolbingo.game.RoomSnapshot.YourBoard;

final class Room {
    private static final int MIN_PLAYERS = 2;
    private static final int MAX_PLAYERS = 8;
    private static final int LINES_TO_WIN = 5;
    private static final long COMPUTER_MOVE_DELAY_MILLIS = 800;

    private final String code;
    private final SequencedMap<String, Player> players = new LinkedHashMap<>();
    private final Player computer;
    private final List<Integer> calledNumbers = new ArrayList<>();
    private final boolean[] called = new boolean[BingoBoard.CELL_COUNT + 1];
    private Phase phase = Phase.LOBBY;
    private int round = 1;
    private UUID matchId = UUID.randomUUID();
    private Difficulty difficulty = Difficulty.NORMAL;
    private int turnSeconds;
    private Long turnDeadline;
    private long turnId;
    private ScheduledFuture<?> scheduledMove;
    private boolean lastCallAutomatic;
    private List<String> winnerIds = List.of();
    private List<String> winnerNames = List.of();
    private FinishReason finishReason;
    private int currentPlayerIndex;
    private long revision;
    private boolean closed;

    Room(String code, boolean solo) {
        this.code = code;
        computer = solo ? new Player("Computer", null) : null;
        if (computer != null) {
            computer.board = BingoBoard.shuffled();
            computer.ready = true;
        }
    }

    String code() {
        return code;
    }

    synchronized RoomSnapshot join(String token, String name, UUID playerKey) {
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
        Player player = new Player(name, playerKey);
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

    synchronized RoomSnapshot settings(String token, Integer seconds, Difficulty newDifficulty) {
        Player player = requireHost(token);
        requireLobby("Change match settings before the game starts.");
        if (seconds != null && seconds != 0 && seconds != 15 && seconds != 30 && seconds != 60) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose no timer, 15, 30, or 60 seconds.");
        }
        if (seconds != null) {
            turnSeconds = seconds;
        }
        if (newDifficulty != null) {
            difficulty = newDifficulty;
        }
        revision++;
        return snapshotFor(player);
    }

    synchronized RoomSnapshot rematch(String token) {
        Player player = requireHost(token);
        if (phase != Phase.FINISHED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Finish the current game before playing again.");
        }
        phase = Phase.LOBBY;
        round++;
        matchId = UUID.randomUUID();
        calledNumbers.clear();
        Arrays.fill(called, false);
        lastCallAutomatic = false;
        winnerIds = List.of();
        winnerNames = List.of();
        finishReason = null;
        currentPlayerIndex = 0;
        for (Player participant : players.values()) {
            participant.ready = false;
            participant.completedLines = 0;
        }
        if (computer != null) {
            computer.board = BingoBoard.shuffled();
            computer.completedLines = 0;
        }
        revision++;
        return snapshotFor(player);
    }

    synchronized LeaveResult leave(String token) {
        Player player = requireMember(token);
        int leavingIndex = phase == Phase.PLAYING ? turnOrder().indexOf(player) : -1;
        players.remove(token);
        if (players.isEmpty()) {
            closed = true;
            clearTurn();
        } else if (phase == Phase.LOBBY) {
            startIfReady();
        } else if (phase == Phase.PLAYING) {
            if (players.size() == 1) {
                finish(FinishReason.FORFEIT, List.of(players.firstEntry().getValue()));
            } else if (leavingIndex < currentPlayerIndex) {
                currentPlayerIndex--;
            } else if (leavingIndex == currentPlayerIndex) {
                currentPlayerIndex %= players.size();
                beginTurn();
            }
        }
        return new LeaveResult(++revision, closed);
    }

    synchronized MoveResult call(String token, Integer number) {
        Player player = requireMember(token);
        if (phase != Phase.PLAYING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "There is no game in progress.");
        }
        List<Player> turnOrder = turnOrder();
        if (player != turnOrder.get(currentPlayerIndex)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Wait for your turn.");
        }
        if (turnDeadline != null && System.currentTimeMillis() >= turnDeadline) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This turn has already timed out.");
        }
        if (number == null || number < 1 || number > BingoBoard.CELL_COUNT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a number from 1 to 25.");
        }
        if (called[number]) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That number has already been called.");
        }

        Award award = play(number, turnOrder, false);
        return new MoveResult(revision, snapshotFor(player), award);
    }

    synchronized void scheduleTurn(ScheduledExecutorService scheduler, Consumer<MoveResult> onMove) {
        if (closed || phase != Phase.PLAYING || scheduledMove != null) {
            return;
        }
        boolean computerTurn = turnOrder().get(currentPlayerIndex) == computer;
        if (turnDeadline == null && !computerTurn) {
            return;
        }
        long remaining = turnDeadline == null ? Long.MAX_VALUE : Math.max(0, turnDeadline - System.currentTimeMillis());
        long delay = computerTurn ? Math.min(COMPUTER_MOVE_DELAY_MILLIS, remaining) : remaining;
        long expectedTurn = turnId;
        scheduledMove = scheduler.schedule(() -> {
            MoveResult result = playAutomatically(expectedTurn);
            if (result == null) {
                scheduleTurn(scheduler, onMove);
            } else {
                onMove.accept(result);
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    private synchronized MoveResult playAutomatically(long expectedTurn) {
        if (closed || phase != Phase.PLAYING || turnId != expectedTurn) {
            return null;
        }
        scheduledMove = null;
        List<Player> turnOrder = turnOrder();
        boolean timedOut = turnDeadline != null && System.currentTimeMillis() >= turnDeadline;
        if (!timedOut && turnOrder.get(currentPlayerIndex) != computer) {
            return null;
        }
        int number = timedOut ? randomUncalled() : chooseComputerCall();
        Award award = play(number, turnOrder, timedOut);
        return new MoveResult(revision, null, award);
    }

    private int randomUncalled() {
        int selection = ThreadLocalRandom.current().nextInt(BingoBoard.CELL_COUNT - calledNumbers.size());
        for (int number = 1; number <= BingoBoard.CELL_COUNT; number++) {
            if (!called[number] && selection-- == 0) {
                return number;
            }
        }
        throw new IllegalStateException("An active round must have an uncalled number.");
    }

    private int chooseComputerCall() {
        if (difficulty == Difficulty.EASY) {
            return randomUncalled();
        }
        int bestNumber = 0;
        int bestScore = -1;
        // The shuffled order breaks ties without looking at anyone else's board.
        for (int number : computer.board) {
            if (called[number]) {
                continue;
            }
            called[number] = true;
            int score = difficulty == Difficulty.HARD
                    ? BingoBoard.strategicScore(computer.board, called)
                    : BingoBoard.countLines(computer.board, called);
            called[number] = false;
            if (score > bestScore) {
                bestNumber = number;
                bestScore = score;
            }
        }
        return bestNumber;
    }

    private Award play(int number, List<Player> turnOrder, boolean timedOut) {
        called[number] = true;
        calledNumbers.add(number);
        lastCallAutomatic = timedOut;
        for (Player participant : turnOrder) {
            participant.completedLines = BingoBoard.countLines(participant.board, called);
        }
        List<Player> winners = turnOrder.stream()
                .filter(participant -> participant.completedLines >= LINES_TO_WIN)
                .toList();
        revision++;
        if (winners.isEmpty()) {
            currentPlayerIndex = (currentPlayerIndex + 1) % turnOrder.size();
            beginTurn();
            return null;
        }
        finish(FinishReason.BINGO, winners);
        List<Winner> ranked = winners.stream()
                .filter(winner -> winner.playerKey != null)
                .map(winner -> new Winner(winner.playerKey, winner.name))
                .toList();
        return new Award(matchId, ranked);
    }

    private void finish(FinishReason reason, List<Player> winners) {
        phase = Phase.FINISHED;
        finishReason = reason;
        winnerIds = winners.stream().map(winner -> winner.id).toList();
        winnerNames = winners.stream().map(winner -> winner.name).toList();
        clearTurn();
    }

    private void beginTurn() {
        clearTurn();
        if (turnSeconds > 0) {
            turnDeadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(turnSeconds);
        }
    }

    private void clearTurn() {
        turnId++;
        turnDeadline = null;
        if (scheduledMove != null) {
            scheduledMove.cancel(false);
            scheduledMove = null;
        }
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
            beginTurn();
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

    private Player requireHost(String token) {
        Player player = requireMember(token);
        if (players.firstEntry().getValue() != player) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the room host can do this.");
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
                code, revision, round, phase, computer != null, players.firstEntry().getValue().id,
                turnSeconds, turnDeadline, difficulty, summaries, new YourBoard(player.id, player.board),
                currentPlayerId, List.copyOf(calledNumbers), lastCallAutomatic, winnerIds, winnerNames, finishReason);
    }

    record LeaveResult(long revision, boolean closed) {}

    record MoveResult(long revision, RoomSnapshot snapshot, Award award) {}

    record Award(UUID matchId, List<Winner> winners) {}

    private static final class Player {
        final String id = UUID.randomUUID().toString();
        final String name;
        final UUID playerKey;
        List<Integer> board = List.of();
        boolean ready;
        int completedLines;

        Player(String name, UUID playerKey) {
            this.name = name;
            this.playerKey = playerKey;
        }
    }
}
