package ru.psychtest.api;

public final class RemoteApiServerMain {
    private RemoteApiServerMain() {
    }

    public static void main(String[] args) throws Exception {
        String configuredPort = System.getenv("PSYCHTEST_API_PORT");
        int port = configuredPort == null || configuredPort.isBlank()
                ? 8081 : Integer.parseInt(configuredPort);
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("PSYCHTEST_API_PORT должен быть от 1 до 65535.");
        }
        RemoteApiServer server = new RemoteApiServer(port);
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        server.start();
        System.out.println("Remote API listening on loopback port " + port
                + "; expose it only through a TLS reverse proxy.");
        Thread.currentThread().join();
    }
}
