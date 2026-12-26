package com.faf.jiggly.pocket.domain.model;

import java.util.List;

/** One page of a user's events; {@code total} counts the events on all pages. */
public record ActivityPage(List<Activity> events, int page, int total, int totalPages) {
}
