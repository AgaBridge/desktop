package agabridge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Shared by the desktop UI and background services. */
public final class Language {
    private static final Path FILE = Path.of(System.getProperty("user.home"), ".agabridge", "language");
    private static volatile boolean english = load();

    private Language() {}

    private static boolean load() {
        try {
            return !"tr".equals(Files.readString(FILE).trim());
        } catch (IOException ignored) {
            return true;
        }
    }

    public static boolean english() { return english; }
    public static String text(String tr, String en) { return english ? en : tr; }

    public static void save(boolean useEnglish) throws IOException {
        Files.createDirectories(FILE.getParent());
        Files.writeString(FILE, useEnglish ? "en" : "tr");
        english = useEnglish;
    }
}
