package com.schoolbingo.game;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import jakarta.annotation.PreDestroy;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.schoolbingo.game.RoomService.JoinedRoom;
import com.schoolbingo.game.RoomSnapshot.Difficulty;

import static com.schoolbingo.game.RoomService.bearerToken;

@RestController
@RequestMapping("/api/rooms")
class RoomController {
    static final String ROOM_TOPIC_PREFIX = "/topic/rooms/";

    private final RoomService rooms;
    private final LeaderboardService leaderboard;
    private final SimpMessagingTemplate messaging;
    private final ScheduledThreadPoolExecutor automaticMoves = new ScheduledThreadPoolExecutor(1);

    RoomController(RoomService rooms, LeaderboardService leaderboard, SimpMessagingTemplate messaging) {
        this.rooms = rooms;
        this.leaderboard = leaderboard;
        this.messaging = messaging;
        automaticMoves.setRemoveOnCancelPolicy(true);
    }

    @PostMapping
    ResponseEntity<JoinedRoom> create(@RequestBody CreateRequest request) {
        return created(rooms.create(request.name(), Boolean.TRUE.equals(request.solo()), request.playerKey()));
    }

    @PostMapping("/{code}/join")
    ResponseEntity<JoinedRoom> join(@PathVariable String code, @RequestBody NameRequest request) {
        JoinedRoom joined = rooms.join(code, request.name(), request.playerKey());
        notifyRoom(joined.room().code(), joined.room().revision());
        return created(joined);
    }

    @GetMapping("/{code}")
    ResponseEntity<RoomSnapshot> snapshot(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        RoomSnapshot snapshot = rooms.find(code).snapshot(bearerToken(authorization));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(snapshot);
    }

    @PostMapping("/{code}/ready")
    RoomSnapshot ready(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody ReadyRequest request) {
        Room room = rooms.find(code);
        return announce(room, room.ready(bearerToken(authorization), request.ready(), request.board()));
    }

    @PostMapping("/{code}/settings")
    RoomSnapshot settings(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody SettingsRequest request) {
        Room room = rooms.find(code);
        return announce(room, room.settings(bearerToken(authorization), request.turnSeconds(), request.difficulty()));
    }

    @PostMapping("/{code}/rematch")
    RoomSnapshot rematch(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        Room room = rooms.find(code);
        return announce(room, room.rematch(bearerToken(authorization)));
    }

    @PostMapping("/{code}/call")
    RoomSnapshot call(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody CallRequest request) {
        Room room = rooms.find(code);
        Room.MoveResult result = room.call(bearerToken(authorization), request.number());
        announceMove(room, result);
        return result.snapshot();
    }

    @PostMapping("/{code}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        Room room = rooms.find(code);
        announce(room, rooms.leave(room, bearerToken(authorization)));
    }

    private RoomSnapshot announce(Room room, RoomSnapshot snapshot) {
        announce(room, snapshot.revision());
        return snapshot;
    }

    private void announce(Room room, long revision) {
        room.scheduleTurn(automaticMoves, move -> Thread.startVirtualThread(() -> announceMove(room, move)));
        notifyRoom(room.code(), revision);
    }

    private void announceMove(Room room, Room.MoveResult move) {
        Room.Award award = move.award();
        if (award != null && !award.winners().isEmpty()) {
            leaderboard.recordResult(award.matchId(), award.winners());
        }
        announce(room, move.revision());
    }

    @PreDestroy
    void stopAutomaticMoves() {
        automaticMoves.shutdownNow();
    }

    private void notifyRoom(String code, long revision) {
        messaging.convertAndSend(ROOM_TOPIC_PREFIX + code, new RoomChange(revision));
    }

    private static ResponseEntity<JoinedRoom> created(JoinedRoom room) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(room);
    }

    record CreateRequest(String name, Boolean solo, UUID playerKey) {}
    record NameRequest(String name, UUID playerKey) {}

    record ReadyRequest(Boolean ready, List<Integer> board) {}

    record CallRequest(Integer number) {}

    record SettingsRequest(Integer turnSeconds, Difficulty difficulty) {}

    record RoomChange(long revision) {}
}
