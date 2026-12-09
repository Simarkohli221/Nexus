package com.nexus.common.id;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Generates and validates 24-character, lowercase hex identifiers in the MongoDB
 * ObjectId layout (4-byte timestamp, 5-byte process-random value, 3-byte counter),
 * so ids created by Spring look and sort like the ids migrated from MongoDB.
 */
public final class ObjectIdGenerator {

    private static final Pattern FORMAT = Pattern.compile("^[0-9a-f]{24}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final byte[] PROCESS_RANDOM = new byte[5];
    private static final AtomicInteger COUNTER = new AtomicInteger(RANDOM.nextInt());

    static {
        RANDOM.nextBytes(PROCESS_RANDOM);
    }

    private ObjectIdGenerator() {
    }

    /** Returns a new id for the current time. */
    public static String generate() {
        return generate(Instant.now());
    }

    static String generate(Instant time) {
        byte[] bytes = new byte[12];
        int seconds = (int) time.getEpochSecond();
        bytes[0] = (byte) (seconds >>> 24);
        bytes[1] = (byte) (seconds >>> 16);
        bytes[2] = (byte) (seconds >>> 8);
        bytes[3] = (byte) seconds;
        System.arraycopy(PROCESS_RANDOM, 0, bytes, 4, 5);
        int counter = COUNTER.getAndIncrement() & 0x00FFFFFF;
        bytes[9] = (byte) (counter >>> 16);
        bytes[10] = (byte) (counter >>> 8);
        bytes[11] = (byte) counter;
        return HexFormat.of().formatHex(bytes);
    }

    /** True when the value is a 24-character lowercase hex id. */
    public static boolean isValid(String value) {
        return value != null && FORMAT.matcher(value).matches();
    }

    /** Creation time encoded in the id (seconds precision). */
    public static Instant timestampOf(String id) {
        if (!isValid(id)) {
            throw new IllegalArgumentException("Invalid id");
        }
        return Instant.ofEpochSecond(Long.parseLong(id.substring(0, 8), 16));
    }
}
