package com.typeahead.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "batch")
public class BatchProperties {
    /** Flush the write buffer at least this often. */
    private long intervalMs = 2000;
    /** ...or as soon as this many distinct queries are buffered. */
    private int size = 500;
    private int trendingLimit = 10;
    private int trendingTtlSeconds = 10;

    public long getIntervalMs() { return intervalMs; }
    public void setIntervalMs(long intervalMs) { this.intervalMs = intervalMs; }
    public int getSize() { return size; }
    public void setSize(int size) { this.size = size; }
    public int getTrendingLimit() { return trendingLimit; }
    public void setTrendingLimit(int trendingLimit) { this.trendingLimit = trendingLimit; }
    public int getTrendingTtlSeconds() { return trendingTtlSeconds; }
    public void setTrendingTtlSeconds(int trendingTtlSeconds) { this.trendingTtlSeconds = trendingTtlSeconds; }
}
