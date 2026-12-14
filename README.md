# School Bingo

A private multiplayer web game based on the pen-and-paper version of Bingo. Spring Boot runs the game, and React draws the lobby and boards.

## Play

Run the included build with Java 21 or newer.

```powershell
java -jar bingo-game.jar
```

Open [http://localhost:8787](http://localhost:8787), enter a name, and create a room. Send the invite link to your friends, or open it in a private browser window to try a second player. A room supports two to eight players.

To play on different devices on the same network, open the game using the host computer’s LAN address and port `8787` before copying the invite link. The host firewall must allow incoming connections on that port. To play together over the internet, run the JAR on a reachable host that supports WebSocket connections and use its public game URL.

## Host on Render

1. Push this project to a Git repository with `render.yaml` at its root. The Docker build compiles both the frontend and backend from source.
2. In the Render Dashboard, create a Blueprint, connect the repository, and apply the configuration. The Blueprint creates one free Docker web service. [Render Blueprint setup](https://render.com/docs/infrastructure-as-code)
3. After the deploy succeeds, open the service’s HTTPS URL, create a room, and copy its invite link. Render supports WebSockets over the same public URL. [Render WebSockets](https://render.com/docs/websocket)

The free service can sleep after 15 minutes without inbound traffic and take about a minute to wake. A restart clears active rooms. [Render free-tier limits](https://render.com/docs/free)

## Rules

1. Fill your private 5×5 board with the numbers 1 through 25, either by placing them or shuffling. There is no free square.
2. Select **Ready**. The round starts when at least two players have joined and everyone in the room is ready. The game picks the starting player at random.
3. On your turn, click an uncalled number. The game crosses it off on every board and passes the turn to the next player.
4. Each full row, column, or main diagonal earns one letter in **BINGO**. One call can complete several lines. Everyone who reaches five lines on the finishing call shares the win.

Rooms live in the running server’s memory. Reloading in the same browser session resumes your seat. Restarting the server clears active rooms.

## Develop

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
```

Spring Boot serves the compiled frontend from the same origin as the API. Run the generated executable JAR in `backend/target` to start the packaged app.

## Game state

REST requests create and join rooms, submit boards, and call numbers. STOMP over WebSocket tells room members when their view should refresh. Spring Boot validates each action, counts lines, and returns each player’s own board with the shared scores and call history.
