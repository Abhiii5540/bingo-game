package com.schoolbingo.game;

import java.util.List;
import java.util.Locale;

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

    private final RoomService rooms;
    private final SimpMessagingTemplate messaging;

    RoomController(RoomService rooms, SimpMessagingTemplate messaging) {
        this.rooms = rooms;
        this.messaging = messaging;
    }

    @PostMapping
    ResponseEntity<JoinedRoom> create(@RequestBody NameRequest request) {
        return created(rooms.create(request.name()));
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
        RoomSnapshot snapshot = rooms.find(code).ready(bearerToken(authorization), request.ready(), request.board());
        notifyRoom(snapshot.code(), snapshot.revision());
        return snapshot;
    }

    @PostMapping("/{code}/call")
    RoomSnapshot call(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody CallRequest request) {
        RoomSnapshot snapshot = rooms.find(code).call(bearerToken(authorization), request.number());
        notifyRoom(snapshot.code(), snapshot.revision());
        return snapshot;
    }

    @PostMapping("/{code}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(
            @PathVariable String code,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        long revision = rooms.find(code).leave(bearerToken(authorization));
        notifyRoom(code.toUpperCase(Locale.ROOT), revision);
    }

    private void notifyRoom(String code, long revision) {
        messaging.convertAndSend(ROOM_TOPIC_PREFIX + code, new RoomChange(revision));
    }

    private static ResponseEntity<JoinedRoom> created(JoinedRoom room) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(room);
    }

    record NameRequest(String name) {}

    record ReadyRequest(Boolean ready, List<Integer> board) {}

    record CallRequest(Integer number) {}

    record RoomChange(long revision) {}
}
