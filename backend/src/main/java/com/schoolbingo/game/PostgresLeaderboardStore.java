package com.schoolbingo.game;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import com.schoolbingo.game.LeaderboardService.Entry;
import com.schoolbingo.game.LeaderboardService.Result;
import com.schoolbingo.game.LeaderboardService.Winner;

final class PostgresLeaderboardStore implements LeaderboardService.Store {
    private final String jdbcUrl;
    private final Properties connectionProperties = new Properties();
    private boolean initialized;

    PostgresLeaderboardStore(String databaseUrl) {
        connectionProperties.setProperty("connectTimeout", "4");
        connectionProperties.setProperty("socketTimeout", "5");
        connectionProperties.setProperty("loginTimeout", "6");
        connectionProperties.setProperty("sslmode", "require");
        jdbcUrl = toJdbcUrl(databaseUrl);
    }

    @Override
    public void record(Result result) throws SQLException {
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try {
                writeResult(connection, result);
                connection.commit();
            } catch (SQLException error) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    error.addSuppressed(rollbackError);
                }
                throw error;
            }
        }
    }

    private void writeResult(Connection connection, Result result) throws SQLException {
        try (PreparedStatement match = connection.prepareStatement("""
                INSERT INTO bingo_leaderboard_matches (match_id) VALUES (?) ON CONFLICT DO NOTHING
                """)) {
            match.setObject(1, result.matchId());
            if (match.executeUpdate() == 0) {
                return;
            }
        }
        try (PreparedStatement point = connection.prepareStatement("""
                INSERT INTO bingo_leaderboard_scores (player_key, display_name, points, updated_at)
                VALUES (?, ?, 1, ?)
                ON CONFLICT (player_key) DO UPDATE
                SET points = bingo_leaderboard_scores.points + 1,
                    display_name = CASE WHEN EXCLUDED.updated_at >= bingo_leaderboard_scores.updated_at
                        THEN EXCLUDED.display_name ELSE bingo_leaderboard_scores.display_name END,
                    updated_at = GREATEST(EXCLUDED.updated_at, bingo_leaderboard_scores.updated_at)
                """)) {
            for (Winner winner : result.winners()) {
                point.setObject(1, winner.playerKey());
                point.setString(2, winner.name());
                point.setLong(3, result.completedAt());
                point.addBatch();
            }
            point.executeBatch();
        }
    }

    @Override
    public List<Entry> entries(int limit) throws SQLException {
        try (Connection connection = connect();
                PreparedStatement query = connection.prepareStatement("""
                        SELECT display_name, points FROM bingo_leaderboard_scores
                        ORDER BY points DESC, LOWER(display_name), display_name, player_key LIMIT ?
                        """)) {
            query.setInt(1, limit);
            try (ResultSet result = query.executeQuery()) {
                List<Entry> scores = new ArrayList<>();
                while (result.next()) {
                    scores.add(new Entry(result.getString("display_name"), result.getLong("points")));
                }
                return scores;
            }
        }
    }

    private Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection(jdbcUrl, connectionProperties);
        try {
            createSchemaIfNeeded(connection);
            return connection;
        } catch (SQLException error) {
            try {
                connection.close();
            } catch (SQLException closingError) {
                error.addSuppressed(closingError);
            }
            throw error;
        }
    }

    private synchronized void createSchemaIfNeeded(Connection connection) throws SQLException {
        if (initialized) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS bingo_leaderboard_matches (match_id UUID PRIMARY KEY)
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS bingo_leaderboard_scores (
                        player_key UUID PRIMARY KEY,
                        display_name VARCHAR(24) NOT NULL,
                        points BIGINT NOT NULL,
                        updated_at BIGINT NOT NULL
                    )
                    """);
        }
        initialized = true;
    }

    private String toJdbcUrl(String databaseUrl) {
        if (databaseUrl.startsWith("jdbc:postgresql:")) {
            return databaseUrl;
        }
        URI address;
        try {
            address = URI.create(databaseUrl);
        } catch (IllegalArgumentException error) {
            throw invalidUrl();
        }
        if (!("postgres".equals(address.getScheme()) || "postgresql".equals(address.getScheme()))
                || address.getHost() == null || address.getPath().length() < 2 || address.getFragment() != null) {
            throw invalidUrl();
        }
        String credentials = address.getRawUserInfo();
        if (credentials != null) {
            String[] parts = credentials.split(":", 2);
            connectionProperties.setProperty("user", decode(parts[0]));
            if (parts.length == 2) {
                connectionProperties.setProperty("password", decode(parts[1]));
            }
        }
        String port = address.getPort() == -1 ? "" : ":" + address.getPort();
        String query = address.getRawQuery() == null ? "" : "?"
                + address.getRawQuery().replaceFirst("(^|&)channel_binding=", "$1channelBinding=");
        return "jdbc:postgresql://" + address.getHost() + port + address.getRawPath() + query;
    }

    private static String decode(String value) {
        return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private static IllegalArgumentException invalidUrl() {
        return new IllegalArgumentException("BINGO_LEADERBOARD_DATABASE_URL must be a PostgreSQL connection URL.");
    }
}
