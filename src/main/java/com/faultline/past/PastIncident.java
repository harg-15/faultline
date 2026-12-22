package com.faultline.past;

/** An incident the team already solved, written down so the next one is solved faster. */
public record PastIncident(String id, String title, String symptoms, String cause, String fix) {
    /** Only what people could see is compared, because that is all a new incident has. */
    String searchText() {
        return title + ". " + symptoms;
    }
}
