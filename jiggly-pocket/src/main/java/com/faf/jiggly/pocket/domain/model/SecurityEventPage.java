package com.faf.jiggly.pocket.domain.model;

import java.util.List;

/** One page of the security events of all accounts; {@code total} counts the events on all pages. */
public record SecurityEventPage(List<SecurityEvent> events, int page, int total, int totalPages) {
}
