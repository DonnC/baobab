package com.baobab.server.api;

public record BaobabErrorResponse(
        String timestamp,
        int status,
        String error,
        String message,
        String path,
        String code
) {
}
