package bisq.tor.updater;

import java.util.Arrays;

public class Version implements Comparable<Version> {

    private final int[] parts;

    public Version(String version) {
        if (version == null || version.isEmpty()) {
            throw new IllegalArgumentException("Version string cannot be null or empty");
        }

        this.parts = Arrays.stream(version.split("\\."))
                .mapToInt(Integer::parseInt)
                .toArray();
    }

    @Override
    public int compareTo(Version other) {
        int maxLength = Math.max(this.parts.length, other.parts.length);

        for (int i = 0; i < maxLength; i++) {
            int thisPart = (i < this.parts.length) ? this.parts[i] : 0;
            int otherPart = (i < other.parts.length) ? other.parts[i] : 0;

            if (thisPart != otherPart) {
                return Integer.compare(thisPart, otherPart);
            }
        }

        return 0;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        return this.compareTo((Version) obj) == 0;
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(parts);
    }
}
