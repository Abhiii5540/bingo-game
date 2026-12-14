package com.schoolbingo.game;

import java.util.List;

record RoomSnapshot(
        String code,
        long revision,
        int round,
        Phase status,
        boolean solo,
        String hostId,
        int turnSeconds,
        Long turnDeadline,
        Difficulty difficulty,
        List<PlayerSummary> players,
        YourBoard you,
        String currentPlayerId,
        List<Integer> calledNumbers,
        boolean lastCallAutomatic,
        List<String> winnerIds,
        List<String> winnerNames,
        FinishReason finishReason) {
    enum Phase {
        LOBBY, PLAYING, FINISHED
    }

    enum FinishReason {
        BINGO, FORFEIT
    }

    enum Difficulty {
        EASY, NORMAL, HARD
    }

    record PlayerSummary(String id, String name, boolean ready, int completedLines, boolean bot) {}

    record YourBoard(String id, List<Integer> board) {}
}
