package com.typeahead.web;

import com.typeahead.model.Suggestion;
import com.typeahead.service.SuggestService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class SuggestController {

    private final SuggestService suggestService;

    public SuggestController(SuggestService suggestService) {
        this.suggestService = suggestService;
    }

    /** GET /suggest?q=<prefix> -> up to 10 suggestions sorted by score desc. */
    @GetMapping("/suggest")
    public List<Suggestion> suggest(@RequestParam(name = "q", required = false) String q) {
        return suggestService.suggest(q);
    }
}
