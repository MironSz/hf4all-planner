package com.hf4all.planner.server.handler;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSyntaxException;
import com.hf4all.planner.api.MultiLegRequest;
import com.hf4all.planner.config.Config;
import com.hf4all.planner.model.SolarMap;
import com.hf4all.planner.pathfinder.Pathfinder;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** {@code POST /api/traverse-legs}: a flight through given Spaces ({@link Pathfinder#traverseLegs}), answered as one JSON document. */
public final class MultiLegHandler implements HttpHandler {

    private final SolarMap map;
    private final Gson gson = new Gson();

    public MultiLegHandler(SolarMap map) {
        this.map = map;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", Config.corsAllowOrigin());
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "POST, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");

        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }

        if (!"POST".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(405, -1);
            return;
        }

        try {
            MultiLegRequest request;
            try (var reader = new InputStreamReader(exchange.getRequestBody(), StandardCharsets.UTF_8)) {
                request = gson.fromJson(reader, MultiLegRequest.class);
            } catch (RuntimeException e) {
                // As in TraverseHandler: a record's own validation (EngineSpec) arrives wrapped, and is bad input.
                if (!(e instanceof JsonParseException)
                        && e.getCause() instanceof IllegalArgumentException bad) {
                    sendJson(exchange, 400, gson.toJson(Map.of("status", "invalid request: " + bad.getMessage())));
                    return;
                }
                throw e;
            }

            String error = validate(request);
            if (error != null) {
                sendJson(exchange, 400, gson.toJson(Map.of("status", error)));
                return;
            }

            sendJson(exchange, 200, gson.toJson(Pathfinder.traverseLegs(map, request)));

        } catch (JsonSyntaxException e) {
            sendJson(exchange, 400, gson.toJson(Map.of("status", "invalid JSON: " + e.getMessage())));
        } catch (Exception e) {
            sendJson(exchange, 500, gson.toJson(Map.of("status", "internal error: " + e.getMessage())));
        }
    }

    private String validate(MultiLegRequest request) {
        String error = Pathfinder.legsValidationError(map, request);
        if (error != null) return error;
        int maxEngines = Config.requestMaxEngines();
        if (request.engines().size() > maxEngines) return "at most " + maxEngines + " engines allowed";
        int maxLegs = Config.requestMaxLegs();
        if (request.legs().size() > maxLegs) return "at most " + maxLegs + " legs allowed";
        return null;
    }

    private void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, body.length);
        try (var os = exchange.getResponseBody()) {
            os.write(body);
        }
    }
}
