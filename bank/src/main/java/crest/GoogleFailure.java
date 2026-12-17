package crest;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;

/** Redirect only known categories, never provider descriptions, codes or credentials. */
final class GoogleFailure {
    private GoogleFailure() {}
    static String reason(Throwable failure) {
        String fallback="google";
        for(Throwable cause=failure;cause!=null;cause=cause.getCause()) {
            if(cause instanceof java.io.IOException) return "connection";
            if("exchange".equals(fallback) && cause instanceof org.springframework.web.client.RestClientResponseException http
                && http.getStatusCode().value()==401) return "client";
            String code;
            if(cause instanceof OAuth2AuthenticationException auth) code=auth.getError().getErrorCode();
            else if(cause instanceof OAuth2AuthorizationException auth) code=auth.getError().getErrorCode();
            else continue;
            switch(code) {
                case "authorization_request_not_found","invalid_state_parameter","invalid_nonce" -> {return "session";}
                case "invalid_client","unauthorized_client" -> {return "client";}
                case "invalid_grant" -> {return "expired";}
                case "access_denied" -> {return "denied";}
                case "redirect_uri_mismatch" -> {return "redirect";}
                case "invalid_id_token","missing_id_token" -> fallback="identity";
                case "invalid_user_info_response" -> fallback="profile";
                case "invalid_token_response" -> fallback="exchange";
            }
        }
        return fallback;
    }
}
