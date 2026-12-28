package kz.dlp.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.error.ProblemCodes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * Origins of the web application ({@code dl.web.origins}). Requests that need no session, such as login and
 * registration, must come from one of them: a page of another site cannot send them in the owner's name
 * (contract, "Authentication"). The first origin is the address of links in emails.
 */
@Component
public class WebOrigins {

    private final List<String> origins;

    WebOrigins(@Value("${dl.web.origins}") String origins) {
        this.origins = Arrays.stream(origins.split(",")).map(String::strip).filter(o -> !o.isEmpty()).toList();
        if (this.origins.isEmpty()) {
            throw new IllegalStateException("Set dl.web.origins (DL_WEB_ORIGINS) to the origin of the web application");
        }
        for (String origin : this.origins) {
            URI uri = URI.create(origin);
            boolean plain = uri.getScheme() != null && uri.getHost() != null && uri.getUserInfo() == null
                    && (uri.getRawPath() == null || uri.getRawPath().isEmpty())
                    && uri.getRawQuery() == null && uri.getRawFragment() == null;
            if (!plain || !(uri.getScheme().equals("https") || uri.getScheme().equals("http"))) {
                throw new IllegalStateException("dl.web.origins takes origins such as https://host, without a path: "
                        + origin);
            }
        }
    }

    /** The address of the web application in links, without a trailing slash. */
    public String primary() {
        return origins.getFirst();
    }

    /** 403 {@code FORBIDDEN} unless the request has an {@code Origin} header equal to one of the origins. */
    public void requireAllowed(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || !origins.contains(origin)) {
            throw ApiException.forbidden(ProblemCodes.FORBIDDEN);
        }
    }
}
