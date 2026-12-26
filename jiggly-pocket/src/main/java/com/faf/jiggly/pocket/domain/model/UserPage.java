package com.faf.jiggly.pocket.domain.model;

import java.util.List;

/** One page of the user list. {@code page} counts from 0. */
public record UserPage(List<UserSummary> users, int page, int totalPages, long totalUsers) {
}
