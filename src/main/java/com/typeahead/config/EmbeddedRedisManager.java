package com.typeahead.config;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import redis.embedded.RedisServer;

import java.util.ArrayList;
import java.util.List;

/**
 * Spawns a real {@code redis-server} process for each LOCAL node listed in
 * {@code redis.nodes} (when {@code redis.embedded=true}). This gives us a genuine
 * multi-node Redis deployment for the distributed cache without Docker.
 *
 * <p>Remote nodes (anything not localhost/127.0.0.1) are assumed to be managed
 * externally and are skipped.
 */
@Component
public class EmbeddedRedisManager {

    private static final Logger log = LoggerFactory.getLogger(EmbeddedRedisManager.class);

    private final RedisProperties props;
    private final List<RedisServer> servers = new ArrayList<>();

    public EmbeddedRedisManager(RedisProperties props) {
        this.props = props;
    }

    @PostConstruct
    public void start() {
        if (!props.isEmbedded()) {
            log.info("redis.embedded=false — using externally managed Redis nodes");
            return;
        }
        for (String node : props.getNodes()) {
            String[] hp = node.split(":");
            String host = hp[0].trim();
            int port = Integer.parseInt(hp[1].trim());
            if (!host.equals("localhost") && !host.equals("127.0.0.1")) {
                log.info("Skipping embedded start for remote node {}", node);
                continue;
            }
            try {
                RedisServer server = RedisServer.newRedisServer()
                        .port(port)
                        .setting("maxmemory 128mb")
                        .setting("maxmemory-policy allkeys-lru")
                        .build();
                server.start();
                servers.add(server);
                log.info("Started embedded Redis node on port {}", port);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to start embedded Redis on port " + port
                        + " (is something already bound there?)", e);
            }
        }
    }

    @PreDestroy
    public void stop() {
        for (RedisServer s : servers) {
            try {
                s.stop();
            } catch (Exception e) {
                log.warn("Error stopping embedded Redis", e);
            }
        }
    }
}
