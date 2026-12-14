package com.schoolbingo.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class BingoBoard {
    private static final int SIDE = 5;
    static final int CELL_COUNT = SIDE * SIDE;

    private BingoBoard() {}

    static List<Integer> shuffled() {
        List<Integer> numbers = new ArrayList<>(CELL_COUNT);
        for (int number = 1; number <= CELL_COUNT; number++) {
            numbers.add(number);
        }
        Collections.shuffle(numbers, ThreadLocalRandom.current());
        return List.copyOf(numbers);
    }

    static List<Integer> validate(List<Integer> numbers) {
        if (numbers == null || numbers.size() != CELL_COUNT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Fill all 25 squares before getting ready.");
        }
        boolean[] seen = new boolean[CELL_COUNT + 1];
        for (Integer number : numbers) {
            if (number == null || number < 1 || number > CELL_COUNT || seen[number]) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use each number from 1 to 25 exactly once.");
            }
            seen[number] = true;
        }
        return List.copyOf(numbers);
    }

    static int countLines(List<Integer> board, boolean[] called) {
        int lines = 0;
        boolean descending = true;
        boolean ascending = true;
        for (int index = 0; index < SIDE; index++) {
            boolean row = true;
            boolean column = true;
            for (int offset = 0; offset < SIDE; offset++) {
                row &= called[board.get(index * SIDE + offset)];
                column &= called[board.get(offset * SIDE + index)];
            }
            if (row) {
                lines++;
            }
            if (column) {
                lines++;
            }
            descending &= called[board.get(index * SIDE + index)];
            ascending &= called[board.get(index * SIDE + SIDE - 1 - index)];
        }
        if (descending) {
            lines++;
        }
        if (ascending) {
            lines++;
        }
        return lines;
    }
}
