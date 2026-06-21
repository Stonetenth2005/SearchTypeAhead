package com.typeahead.web;

import com.typeahead.model.Suggestion;
import com.typeahead.service.TrendingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class TrendingController {

    private final TrendingService trendingService;

    public TrendingController(TrendingService trendingService) {
        this.trendingService = trendingService;
    }

    /** GET /trending -> top queries by decayed recency. */
    @GetMapping("/trending")
    public List<Suggestion> trending() {
        return trendingService.trending();
    }
}
