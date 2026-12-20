package servermultitool.core.statuscard;

import java.net.URI;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import servermultitool.core.alert.DiscordWebhookSink;

/** The parts of a (secret) webhook link, {@code .../webhooks/<number>/<token>}, and the addresses made from it. */
public final class WebhookLink {
    private static final Pattern PATH = Pattern.compile(".*/webhooks/(\\d+)/[^/]+/?");

    private WebhookLink() {
    }

    /** Empty when the text is not a webhook link. */
    public static Optional<URI> parse(String text) {
        return DiscordWebhookSink.parseUrl(text)
                .filter(u -> u.getRawPath() != null && PATH.matcher(u.getRawPath()).matches());
    }

    /** The webhook's number; it is not secret. */
    public static String id(URI link) {
        Matcher m = PATH.matcher(link.getRawPath());
        if (!m.matches()) {
            throw new IllegalArgumentException("not a webhook link");
        }
        return m.group(1);
    }

    /** Where a new message goes; Discord then answers with the message. */
    static URI post(URI link) {
        return with(link, "", "wait=true");
    }

    /** Where a message the webhook posted is edited. */
    static URI message(URI link, String messageId) {
        return with(link, "/messages/" + messageId, null);
    }

    private static URI with(URI link, String more, String query) {
        String path = link.getRawPath().endsWith("/")
                ? link.getRawPath().substring(0, link.getRawPath().length() - 1) : link.getRawPath();
        String own = link.getRawQuery();
        String all = own == null ? query : query == null ? own : own + "&" + query;
        return URI.create(link.getScheme() + "://" + link.getRawAuthority() + path + more + (all == null ? "" : "?" + all));
    }
}
