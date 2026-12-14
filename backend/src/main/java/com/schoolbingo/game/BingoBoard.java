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
    private static final int[][] LINES = lines();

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
        int completed = 0;
        for (int[] line : LINES) {
            if (countMarks(board, called, line) == SIDE) {
                completed++;
            }
        }
        return completed;
    }

    static int strategicScore(List<Integer> board, boolean[] called) {
        int score = 0;
        for (int[] line : LINES) {
            int marks = countMarks(board, called, line);
            // Prioritize completed lines, then favor lines close to completion.
            score += marks == SIDE ? 256 : 1 << marks;
        }
        return score;
    }

    private static int countMarks(List<Integer> board, boolean[] called, int[] line) {
        int marks = 0;
        for (int cell : line) {
            if (called[board.get(cell)]) {
                marks++;
            }
        }
        return marks;
    }

    private static int[][] lines() {
        int[][] lines = new int[SIDE * 2 + 2][SIDE];
        for (int index = 0; index < SIDE; index++) {
            for (int offset = 0; offset < SIDE; offset++) {
                lines[index][offset] = index * SIDE + offset;
                lines[SIDE + index][offset] = offset * SIDE + index;
            }
            lines[SIDE * 2][index] = index * SIDE + index;
            lines[SIDE * 2 + 1][index] = index * SIDE + SIDE - 1 - index;
        }
        return lines;
    }
}
