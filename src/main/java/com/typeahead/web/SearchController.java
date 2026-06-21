package com.typeahead.web;

import com.typeahead.service.SearchService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class SearchController {

    private final SearchService searchService;

    public SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    public record SearchRequest(String query) {}

    /** POST /search {"query":"..."} -> {"message":"Searched"}, buffers a count update. */
    @PostMapping("/search")
    public Map<String, String> search(@RequestBody(required = false) SearchRequest body) {
        String query = body == null ? null : body.query();
        return searchService.submit(query);
    }
}
