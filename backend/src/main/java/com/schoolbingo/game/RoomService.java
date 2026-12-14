package com.schoolbingo.game;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class RoomService {
    private static final int CODE_LENGTH = 7;
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int NAME_LIMIT = 24;

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Room> rooms = new ConcurrentHashMap<>();

    JoinedRoom create(String requestedName, boolean solo, UUID playerKey) {
        String name = validateName(requestedName);
        while (true) {
            String code = randomRoomCode();
            Room room = new Room(code, solo);
            JoinedRoom result = joinRoom(room, name, playerKey);
            if (rooms.putIfAbsent(code, room) == null) {
                return result;
            }
        }
    }

    JoinedRoom join(String code, String requestedName, UUID playerKey) {
        return joinRoom(find(code), validateName(requestedName), playerKey);
    }

    long leave(Room room, String token) {
        Room.LeaveResult result = room.leave(token);
        if (result.closed()) {
            rooms.remove(room.code(), room);
        }
        return result.revision();
    }

    Room find(String code) {
        Room room = rooms.get(code.toUpperCase(Locale.ROOT));
        if (room == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This room could not be found.");
        }
        return room;
    }

    static String bearerToken(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Join this room to continue.");
        }
        String token = authorization.substring(7).strip();
        if (token.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Join this room to continue.");
        }
        return token;
    }

    private JoinedRoom joinRoom(Room room, String name, UUID playerKey) {
        byte[] tokenBytes = new byte[32];
        random.nextBytes(tokenBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        return new JoinedRoom(token, room.join(token, name, playerKey));
    }

    private String randomRoomCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int index = 0; index < CODE_LENGTH; index++) {
            code.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    private static String validateName(String requestedName) {
        String name = requestedName == null ? "" : requestedName.strip();
        if (name.isBlank() || name.length() > NAME_LIMIT || name.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a name between 1 and 24 characters.");
        }
        return name;
    }

    record JoinedRoom(String token, RoomSnapshot room) {}
}
