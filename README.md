# Bingo Club

The school pen-and-paper Bingo game, playable online in private rooms for 2–8 players or solo against the computer. Built with Spring Boot and React, with live updates over WebSockets.

## Play

**[Play Bingo Club](https://bingo-club-vhua.onrender.com/)**

1. Enter your name and select **Create room**.
2. Select **Invite friends**, copy the room link, and send it to your friends. They can open it, enter their names, and select **Join room**.
3. Arrange or shuffle your boards and select **Ready to play**. The game starts when everyone in the room is ready and at least two players have joined.

For a solo match, select **Play vs computer** on the home screen and choose Easy, Normal, or Hard in the lobby. The computer plays its turns automatically.

The host can leave the turn timer off or choose 15, 30, or 60 seconds. When a turn expires, the game calls a random uncalled number and passes the turn. After the winner popup, the host can select **Play Again** to set up a new round in the same room.

## Rules

1. Fill your private 5×5 board with the numbers 1 through 25, either by placing them or shuffling. There is no free square.
2. Select **Ready**. The round starts when at least two players have joined and everyone in the room is ready. The game picks the starting player at random.
3. On your turn, click an uncalled number. The game crosses it off on every board and passes the turn to the next player.
4. Each full row, column, or main diagonal is highlighted and earns one letter in **BINGO**. One call can complete several lines. Everyone who reaches five lines on the finishing call shares the win.

Rooms live in the running server’s memory. Reloading in the same browser session resumes your seat. Restarting the server clears active rooms.

## All-time leaderboard

Each human Bingo winner earns one point, including every human who shares a win. The computer and wins by forfeit earn zero points. Winning display names are visible on the public leaderboard. Points follow the player profile saved in the browser, even when changing its display name.

## Develop locally

Install JDK 21, Maven 3.9+, and Node.js 22.12+ or 24. Run `mvn -version` to check Maven is using JDK 21. If it points to an older Java installation, set `JAVA_HOME` to your JDK 21 directory. Run the backend and frontend in separate terminals from the project directory.

```powershell
cd backend
mvn spring-boot:run
```

```powershell
cd frontend
npm ci
npm run dev
```

Open [http://localhost:5173](http://localhost:5173). Vite forwards API and WebSocket traffic to Spring Boot on port `8787`.

To package both parts into one deployable JAR, build the frontend before packaging the backend.

```powershell
cd frontend
npm ci
npm run build
cd ../backend
mvn package
java -jar target/bingo-game-1.0.0.jar
```

Open [http://localhost:8787](http://localhost:8787) for the packaged app. To invite players on the same network, open the game using your computer’s LAN address and port `8787` before copying the invite link.

Local scores are saved to `data/leaderboard.json` by default. Set `BINGO_LEADERBOARD_FILE` to use another path. For shared scores that survive redeploys, set `BINGO_LEADERBOARD_DATABASE_URL` to a PostgreSQL connection string. Bingo Club creates its leaderboard tables on first use.

## Game state

REST requests create and join rooms, submit boards, and call numbers. STOMP over WebSocket tells room members when their view should refresh. Spring Boot validates each action, counts lines, and returns each player’s own board with the shared scores and call history.
