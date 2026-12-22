package com.faultline.incident;

/** Something that was released shortly before the incident. */
public record Change(String id, String title, String author, String diff) {}
