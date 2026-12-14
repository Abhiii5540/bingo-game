package com.schoolbingo.game;

import java.util.List;

record RoomSnapshot(
        String code,
        long revision,
        Phase status,
        List<PlayerSummary> players,
        YourBoard you,
        String currentPlayerId,
        List<Integer> calledNumbers,
        List<String> winnerIds) {
    enum Phase {
        LOBBY, PLAYING, FINISHED
    }

    record PlayerSummary(String id, String name, boolean ready, int completedLines) {}

    record YourBoard(String id, List<Integer> board) {}
}
