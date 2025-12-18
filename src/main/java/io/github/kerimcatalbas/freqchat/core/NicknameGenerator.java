package io.github.kerimcatalbas.freqchat.core;

import java.util.List;
import java.util.UUID;

public class NicknameGenerator {

    private static final List<String> NAMES = List.of(
            "Falcon", "Echo", "Nova", "Pixel", "Rogue", "Orbit"
    );

    public static String random() {
        String base = NAMES.get((int)(Math.random() * NAMES.size()));
        return base + "-" + UUID.randomUUID().toString().substring(0, 4);
    }
}
