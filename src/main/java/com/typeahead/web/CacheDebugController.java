package com.typeahead.web;

import com.typeahead.cache.CacheRouter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GET /cache/debug?prefix=<p> -> which Redis node owns the prefix key and
 * whether it is currently a cache hit. Evidence for consistent-hash routing.
 */
@RestController
public class CacheDebugController {

    private final CacheRouter cache;

    public CacheDebugController(CacheRouter cache) {
        this.cache = cache;
    }

    @GetMapping("/cache/debug")
    public Map<String, Object> debug(@RequestParam(name = "prefix", required = false) String prefix) {
        String normalized = prefix == null ? "" : prefix.strip().toLowerCase();
        String cacheKey = "sugg:" + normalized;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("prefix", normalized);
        out.put("cacheKey", cacheKey);
        out.put("ownerNode", cache.ownerNode(cacheKey));
        out.put("hit", cache.suggestionsCached(normalized));
        return out;
    }
}
