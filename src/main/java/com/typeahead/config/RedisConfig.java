package com.typeahead.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.util.LinkedHashMap;
import java.util.Map;

@Configuration
public class RedisConfig {

    /**
     * One Jedis connection pool per node, keyed by its "host:port" id (which is
     * also the id used on the consistent-hash ring).
     *
     * <p>Depends on {@link EmbeddedRedisManager} so embedded servers are up
     * before any pool is used.
     */
    @Bean
    @DependsOn("embeddedRedisManager")
    public Map<String, JedisPool> jedisPools(RedisProperties props) {
        JedisPoolConfig cfg = new JedisPoolConfig();
        cfg.setMaxTotal(32);
        cfg.setMaxIdle(8);
        cfg.setMinIdle(2);
        cfg.setTestOnBorrow(true);

        Map<String, JedisPool> pools = new LinkedHashMap<>();
        for (String node : props.getNodes()) {
            String[] hp = node.split(":");
            String host = hp[0].trim();
            int port = Integer.parseInt(hp[1].trim());
            pools.put(node, new JedisPool(cfg, host, port, 2000));
        }
        return pools;
    }
}
