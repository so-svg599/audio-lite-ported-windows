package android.net;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Implémentation JVM minimale de android.net.Uri (mêmes noms de méthodes que sous Android). */
public final class Uri {
    private static final Pattern P = Pattern.compile(
            "^(?:([^:/?#]+):)?(?://([^/?#]*))?([^?#]*)(?:\\?([^#]*))?(?:#(.*))?$", Pattern.DOTALL);
    public static final Uri EMPTY = new Uri("");

    private final String raw;
    private final String scheme;
    private final String authority;
    private final String encodedPath;
    private final String encodedQuery;
    private final String fragment;

    private Uri(String raw) {
        this.raw = raw == null ? "" : raw;
        Matcher m = P.matcher(this.raw);
        if (m.matches()) {
            scheme = m.group(1);
            authority = m.group(2);
            encodedPath = m.group(3) == null ? "" : m.group(3);
            encodedQuery = m.group(4);
            fragment = m.group(5);
        } else {
            scheme = null; authority = null; encodedPath = this.raw; encodedQuery = null; fragment = null;
        }
    }

    public static Uri parse(String s) { return new Uri(s); }

    public static Uri fromFile(File f) { return new Uri(f.toURI().toString()); }

    public static Uri withAppendedPath(Uri base, String segment) {
        String b = base.toString();
        String q = "";
        int qi = b.indexOf('?');
        if (qi >= 0) { q = b.substring(qi); b = b.substring(0, qi); }
        return new Uri((b.endsWith("/") ? b : b + "/") + encode(segment) + q);
    }

    public String getScheme() { return scheme; }
    public String getAuthority() { return authority == null ? null : decode(authority); }
    public String getEncodedAuthority() { return authority; }
    public String getEncodedPath() { return encodedPath; }
    public String getPath() { return encodedPath.isEmpty() && authority == null && scheme != null ? null : decode(encodedPath); }
    public String getEncodedQuery() { return encodedQuery; }
    public String getQuery() { return encodedQuery == null ? null : decode(encodedQuery); }
    public String getFragment() { return fragment == null ? null : decode(fragment); }
    public boolean isAbsolute() { return scheme != null; }
    public boolean isHierarchical() { return true; }

    public String getHost() {
        if (authority == null) return null;
        String a = authority;
        int at = a.lastIndexOf('@');
        if (at >= 0) a = a.substring(at + 1);
        if (a.startsWith("[")) {
            int end = a.indexOf(']');
            return end > 0 ? a.substring(0, end + 1) : a;
        }
        int colon = a.lastIndexOf(':');
        if (colon >= 0) a = a.substring(0, colon);
        return a.isEmpty() ? null : decode(a);
    }

    public int getPort() {
        if (authority == null) return -1;
        String a = authority;
        int at = a.lastIndexOf('@');
        if (at >= 0) a = a.substring(at + 1);
        int colon = a.lastIndexOf(':');
        if (colon < 0 || a.endsWith("]")) return -1;
        try { return Integer.parseInt(a.substring(colon + 1)); } catch (NumberFormatException e) { return -1; }
    }

    public List<String> getPathSegments() {
        List<String> out = new ArrayList<>();
        for (String s : encodedPath.split("/")) if (!s.isEmpty()) out.add(decode(s));
        return out;
    }

    public String getLastPathSegment() {
        List<String> segs = getPathSegments();
        return segs.isEmpty() ? null : segs.get(segs.size() - 1);
    }

    public Set<String> getQueryParameterNames() {
        Set<String> out = new LinkedHashSet<>();
        if (encodedQuery == null) return out;
        for (String part : encodedQuery.split("&")) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            out.add(decode(eq < 0 ? part : part.substring(0, eq)));
        }
        return out;
    }

    public String getQueryParameter(String key) {
        if (encodedQuery == null) return null;
        for (String part : encodedQuery.split("&")) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            String k = decode(eq < 0 ? part : part.substring(0, eq));
            if (k.equals(key)) return eq < 0 ? "" : decodeQuery(part.substring(eq + 1));
        }
        return null;
    }

    public Builder buildUpon() {
        Builder b = new Builder();
        b.scheme = scheme; b.authority = authority; b.path = encodedPath;
        b.query = encodedQuery; b.fragment = fragment;
        return b;
    }

    @Override public String toString() { return raw; }
    @Override public boolean equals(Object o) { return o instanceof Uri && ((Uri) o).raw.equals(raw); }
    @Override public int hashCode() { return raw.hashCode(); }

    public static String encode(String s) { return encode(s, null); }

    public static String encode(String s, String allow) {
        if (s == null) return null;
        StringBuilder out = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || "_-!.~'()*".indexOf(c) >= 0 || (allow != null && c < 128 && allow.indexOf(c) >= 0);
            if (ok) out.append((char) c);
            else out.append('%').append(String.format("%02X", c));
        }
        return out.toString();
    }

    public static String decode(String s) {
        if (s == null) return null;
        if (s.indexOf('%') < 0) return s;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] src = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < src.length; i++) {
            if (src[i] == '%' && i + 2 < src.length) {
                int hi = Character.digit(src[i + 1], 16), lo = Character.digit(src[i + 2], 16);
                if (hi >= 0 && lo >= 0) { out.write((hi << 4) | lo); i += 2; continue; }
            }
            out.write(src[i]);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String decodeQuery(String s) { return decode(s.replace('+', ' ')); }

    public static final class Builder {
        String scheme, authority, path = "", query, fragment;
        public Builder scheme(String s) { scheme = s; return this; }
        public Builder authority(String a) { authority = a; return this; }
        public Builder encodedAuthority(String a) { authority = a; return this; }
        public Builder path(String p) { path = encode(p, "/"); return this; }
        public Builder encodedPath(String p) { path = p; return this; }
        public Builder appendPath(String segment) {
            path = (path.endsWith("/") ? path : path + "/") + encode(segment);
            return this;
        }
        public Builder appendEncodedPath(String segment) {
            path = (path.endsWith("/") ? path : path + "/") + segment;
            return this;
        }
        public Builder query(String q) { query = q == null ? null : encode(q, "=&"); return this; }
        public Builder encodedQuery(String q) { query = q; return this; }
        public Builder appendQueryParameter(String k, String v) {
            String pair = encode(k) + "=" + encode(v);
            query = (query == null || query.isEmpty()) ? pair : query + "&" + pair;
            return this;
        }
        public Builder clearQuery() { query = null; return this; }
        public Builder fragment(String f) { fragment = f == null ? null : encode(f); return this; }
        public Uri build() {
            StringBuilder sb = new StringBuilder();
            if (scheme != null) sb.append(scheme).append(':');
            if (authority != null) sb.append("//").append(authority);
            sb.append(path == null ? "" : path);
            if (query != null) sb.append('?').append(query);
            if (fragment != null) sb.append('#').append(fragment);
            return new Uri(sb.toString());
        }
        @Override public String toString() { return build().toString(); }
    }
}
