package crest;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.web.filter.OncePerRequestFilter;

/** Keep credentials out of URL parameters without interfering with the Google callback. */
final class PrivateParameters extends OncePerRequestFilter {
    private static final Set<String> PRIVATE=Set.of("username","password","pin","code","_csrf","token","secret","recovery");

    @Override
    protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        String query=request.getQueryString();
        if(query!=null && "POST".equals(request.getMethod())) {
            for(String pair:query.split("&")) {
                int end=pair.indexOf('=');
                String key;
                try {
                    key=URLDecoder.decode(end<0?pair:pair.substring(0,end),StandardCharsets.UTF_8);
                } catch(IllegalArgumentException invalid) {
                    response.setStatus(400);
                    return;
                }
                if(PRIVATE.contains(key.toLowerCase(Locale.ROOT))) {
                    response.setStatus(400);
                    return;
                }
            }
        }
        chain.doFilter(request,response);
    }
}
