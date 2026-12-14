package com.schoolbingo.game;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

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

import static com.schoolbingo.game.RoomService.bearerToken;

@RestController
@RequestMapping("/api/rooms")
class RoomController {
    static final String ROOM_TOPIC_PREFIX = "/topic/rooms/";
    private static final long COMPUTER_MOVE_DELAY_MILLIS = 800;

    private final RoomService rooms;
    private final SimpMessagingTemplate messaging;
    private final ScheduledExecutorService computerMoves = Executors.newSingleThreadScheduledExecutor();

    RoomController(RoomService rooms, SimpMessagingTemplate messaging) {
        this.rooms = rooms;
        this.messaging = messaging;
    }

    @PostMapping
    ResponseEntity<JoinedRoom> create(@RequestBody CreateRequest request) {
        return created(rooms.create(request.name(), Boolean.TRUE.equals(request.solo())));
    }

    @PostMapping("/{code}/join")
    ResponseEntity<JoinedRoom> join(@PathVariable String code, @RequestBody NameRequest request) {
        JoinedRoom joined = rooms.join(code, request.name());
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

    @PostMapping("/{code}/call")
    RoomSnapshot call(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody CallRequest request) {
        Room room = rooms.find(code);
        return announce(room, room.call(bearerToken(authorization), request.number()));
    }

    @PostMapping("/{code}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        long revision = rooms.leave(code, bearerToken(authorization));
        notifyRoom(code.toUpperCase(Locale.ROOT), revision);
    }

    private RoomSnapshot announce(Room room, RoomSnapshot snapshot) {
        notifyRoom(snapshot.code(), snapshot.revision());
        if (snapshot.solo() && snapshot.players().stream()
                .anyMatch(player -> player.bot() && player.id().equals(snapshot.currentPlayerId()))) {
            computerMoves.schedule(() -> {
                Long revision = room.callComputer(snapshot.revision());
                if (revision != null) {
                    notifyRoom(snapshot.code(), revision);
                }
            }, COMPUTER_MOVE_DELAY_MILLIS, TimeUnit.MILLISECONDS);
        }
        return snapshot;
    }

    @PreDestroy
    void stopComputerMoves() {
        computerMoves.shutdownNow();
    }

    private void notifyRoom(String code, long revision) {
        messaging.convertAndSend(ROOM_TOPIC_PREFIX + code, new RoomChange(revision));
    }

    private static ResponseEntity<JoinedRoom> created(JoinedRoom room) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(room);
    }

    record CreateRequest(String name, Boolean solo) {}
    record NameRequest(String name) {}

    record ReadyRequest(Boolean ready, List<Integer> board) {}

    record CallRequest(Integer number) {}

    record RoomChange(long revision) {}
}
