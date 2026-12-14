package com.schoolbingo.game;

import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LeaderboardController {
    private final LeaderboardService leaderboard;

    LeaderboardController(LeaderboardService leaderboard) {
        this.leaderboard = leaderboard;
    }

    @GetMapping("/api/leaderboard")
    ResponseEntity<List<LeaderboardService.Entry>> entries() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(leaderboard.entries());
    }
}
