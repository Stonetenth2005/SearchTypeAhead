package com.typeahead.web;

import com.typeahead.model.Suggestion;
import com.typeahead.service.SearchService;
import com.typeahead.service.SuggestService;
import com.typeahead.service.TrendingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {SuggestController.class, SearchController.class, TrendingController.class})
class ControllersWebTest {

    @Autowired MockMvc mvc;

    @MockBean SuggestService suggestService;
    @MockBean SearchService searchService;
    @MockBean TrendingService trendingService;

    @Test
    void suggestReturnsJsonArray() throws Exception {
        when(suggestService.suggest("iph"))
                .thenReturn(List.of(new Suggestion("iphone", 100000), new Suggestion("iphone 15", 85000)));

        mvc.perform(get("/suggest").param("q", "iph"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].query").value("iphone"))
                .andExpect(jsonPath("$[1].query").value("iphone 15"));
    }

    @Test
    void searchReturnsSearchedMessage() throws Exception {
        when(searchService.submit(any())).thenReturn(Map.of("message", "Searched"));

        mvc.perform(post("/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"iphone\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Searched"));
    }
}
