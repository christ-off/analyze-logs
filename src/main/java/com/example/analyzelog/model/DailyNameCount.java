package com.example.analyzelog.model;

import java.time.LocalDate;

// One row of a "per day, per name" aggregation — feeds the stacked-by-day-per-category chart.
public record DailyNameCount(LocalDate day, String name, long count) {}