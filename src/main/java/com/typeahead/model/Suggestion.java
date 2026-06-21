package com.typeahead.model;

/** A single typeahead suggestion: the matched query and its ranking score. */
public record Suggestion(String query, double score) {}
