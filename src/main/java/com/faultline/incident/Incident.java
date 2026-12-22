package com.faultline.incident;

import java.util.List;
import java.util.Map;

/**
 * @param startsAtSecond when the problem began, counted from the start of the recording; null if unknown
 * @param metrics        name -> list of [second, value]; a value can be null when the app didn't answer
 */
public record Incident(String id, String title, String symptom, Integer startsAtSecond,
                       Map<String, List<Double[]>> metrics, List<Change> changes, List<String> log,
                       boolean fromVisitor) {}
