package com.schoolbingo.game;

import java.util.List;

record RoomSnapshot(
        String code,
        long revision,
        Phase status,
        boolean solo,
        List<PlayerSummary> players,
        YourBoard you,
        String currentPlayerId,
        List<Integer> calledNumbers,
        List<String> winnerIds,
        FinishReason finishReason) {
    enum Phase {
        LOBBY, PLAYING, FINISHED
    }

    enum FinishReason {
        BINGO, FORFEIT
    }

    record PlayerSummary(String id, String name, boolean ready, int completedLines, boolean bot) {}

    record YourBoard(String id, List<Integer> board) {}
}
