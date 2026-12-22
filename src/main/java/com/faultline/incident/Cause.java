package com.faultline.incident;

import java.util.Arrays;
import java.util.stream.Collectors;

/** The kinds of root cause a report can name. A fixed list makes answers easy to check and score. */
public enum Cause {
    DB_POOL_EXHAUSTED("Requests wait for a free database connection because all of them are in use"),
    DB_SLOW_QUERY("A database query itself takes very long to run"),
    DB_DEADLOCK("Transactions lock the same rows in a different order and block each other"),
    DB_SCHEMA_MISMATCH("The code uses a table or column that the database does not have"),
    DB_CONNECTION_FAILED("The database refuses the connection, for example because of a wrong password"),
    MEMORY_LEAK("Memory keeps filling up until the app runs out of it"),
    THREAD_POOL_EXHAUSTED("All web server threads are busy, so requests wait in a queue"),
    DOWNSTREAM_TIMEOUT("Another service answers too slowly or not at all"),
    DOWNSTREAM_ERROR("Another service is reachable but returns server errors such as 503"),
    BAD_CONFIG("A setting is wrong, such as an address or a key for another service"),
    BAD_RESPONSE_FORMAT("Another service answered, but the code could not read the format of the answer"),
    CODE_BUG("A mistake in our own code, such as a null value, endless recursion or a wrong calculation"),
    DISK_FULL("There is no space left to write files"),
    TRAFFIC_SPIKE("Far more requests than usual arrive, with no change that explains it"),
    NOT_SURE("The data does not show a clear cause");

    public final String meaning;

    Cause(String meaning) {
        this.meaning = meaning;
    }

    public static String describeAll() {
        return Arrays.stream(values()).map(c -> c + ": " + c.meaning).collect(Collectors.joining("\n"));
    }
}
