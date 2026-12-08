package com.nexus.document;

import com.nexus.application.entity.DocumentType;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Safe, unique ZIP entry names built from user-supplied upload names.
 *
 * <p>Every entry is a single flat file name: directory parts, drive letters, "..", control
 * characters and characters reserved on Windows are removed, so extracting the archive can
 * never write outside the target folder ("zip slip") or fail on common file systems.
 */
final class ArchiveEntryNames {

    static final int MAX_CHARS = 100;

    private final Set<String> used = new HashSet<>();

    /** A name such as {@code "id - Aadhaar card.pdf"}, unique within this archive. */
    String forDocument(DocumentType type, String originalName, String contentType) {
        return unique(type.value() + " - " + clean(originalName, type.value()), extension(contentType));
    }

    /** A fixed name (generated files), still made unique. */
    String fixed(String name) {
        int dot = name.lastIndexOf('.');
        return unique(name.substring(0, dot), name.substring(dot));
    }

    static String clean(String originalName, String fallback) {
        String name = originalName == null ? "" : Normalizer.normalize(originalName, Normalizer.Form.NFC);
        name = name.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);          // drop any directory part
        name = name.replaceAll("[\\p{Cntrl}\\p{Cf}<>:\"|?*]", "_");    // control, bidi and reserved chars
        name = name.replaceAll("_+", "_").strip();
        name = name.replaceAll("^[.\\s]+|[.\\s]+$", "");          // no leading/trailing dots ("..")
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;     // the extension comes from the real type
        if (base.codePointCount(0, base.length()) > MAX_CHARS) {
            base = base.substring(0, base.offsetByCodePoints(0, MAX_CHARS)).strip();
        }
        if (base.isEmpty() || isReservedWindowsName(base)) {
            base = fallback + (base.isEmpty() ? "" : "_" + base);
        }
        return base;
    }

    private String unique(String base, String extension) {
        String candidate = base + extension;
        for (int n = 2; !used.add(candidate.toLowerCase(Locale.ROOT)); n++) {
            candidate = base + " (" + n + ")" + extension;
        }
        return candidate;
    }

    private static String extension(String contentType) {
        if (contentType == null) {
            return ".bin";
        }
        return switch (contentType.toLowerCase(Locale.ROOT)) {
            case "application/pdf" -> ".pdf";
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            default -> ".bin";
        };
    }

    private static boolean isReservedWindowsName(String base) {
        return base.toUpperCase(Locale.ROOT).matches("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]");
    }
}
