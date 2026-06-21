package com.typeahead.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "redis")
public class RedisProperties {
    /** Comma-separated host:port list, e.g. localhost:6379,localhost:6380. */
    private List<String> nodes = List.of("localhost:6379");
    /** Virtual nodes per physical node on the hash ring. */
    private int vnodes = 150;
    /** When true, spawn a real redis-server for each local node at startup. */
    private boolean embedded = true;

    public List<String> getNodes() { return nodes; }
    public void setNodes(List<String> nodes) { this.nodes = nodes; }
    public int getVnodes() { return vnodes; }
    public void setVnodes(int vnodes) { this.vnodes = vnodes; }
    public boolean isEmbedded() { return embedded; }
    public void setEmbedded(boolean embedded) { this.embedded = embedded; }
}
