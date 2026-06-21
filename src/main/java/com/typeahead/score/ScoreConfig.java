package com.typeahead.score;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "score")
public class ScoreConfig {
    /** true = recency-aware ranking (the 20% feature); false = pure total_count. */
    private boolean enhancedRanking = true;
    /** Weight on log10(total_count + 1). */
    private double w1 = 1.0;
    /** Weight on decayed recent_score. */
    private double w2 = 2.0;
    /** Recency half-life in seconds. */
    private double halfLifeSeconds = 3600;
    /** Suggestion cache TTL in seconds. */
    private int cacheTtlSeconds = 45;
    /** Longest prefix length we cache / invalidate. */
    private int maxPrefixLen = 12;

    public boolean isEnhancedRanking() { return enhancedRanking; }
    public void setEnhancedRanking(boolean enhancedRanking) { this.enhancedRanking = enhancedRanking; }
    public double getW1() { return w1; }
    public void setW1(double w1) { this.w1 = w1; }
    public double getW2() { return w2; }
    public void setW2(double w2) { this.w2 = w2; }
    public double getHalfLifeSeconds() { return halfLifeSeconds; }
    public void setHalfLifeSeconds(double halfLifeSeconds) { this.halfLifeSeconds = halfLifeSeconds; }
    public int getCacheTtlSeconds() { return cacheTtlSeconds; }
    public void setCacheTtlSeconds(int cacheTtlSeconds) { this.cacheTtlSeconds = cacheTtlSeconds; }
    public int getMaxPrefixLen() { return maxPrefixLen; }
    public void setMaxPrefixLen(int maxPrefixLen) { this.maxPrefixLen = maxPrefixLen; }
}
