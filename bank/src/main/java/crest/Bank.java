package crest;

import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
public class Bank {
    public static void main(String[] args) throws Exception {
        if (Boolean.getBoolean("crest.desktop")) local.Desktop.start();
        SpringApplication.run(Bank.class,args);
        if (Boolean.getBoolean("crest.desktop")) local.Desktop.ready();
    }

    @Bean BCryptPasswordEncoder encoder() { return new BCryptPasswordEncoder(12); }

    @Bean UserDetailsService users(Customers customers) {
        return username -> customers.login(username);
    }

    @Bean SecurityFilterChain security(HttpSecurity http, Customers customers, Authenticator mfa, Environment env,
                                     com.fasterxml.jackson.databind.ObjectMapper mapper) throws Exception {
        http.requestCache(cache->cache.disable())
            .addFilterBefore(new PrivateParameters(),CsrfFilter.class);
        http.authorizeHttpRequests(a -> a
                .requestMatchers("/","/index.html","/login","/api/code","/api/reset","/error","/style.css",
                    "/app.js","/crest.svg","/api/csrf").permitAll()
                .requestMatchers(FrontendAssets.SCRIPTS).permitAll()
                .requestMatchers("/api/mfa/verify").authenticated()
                .anyRequest().access((auth,context)->{
                    var session=context.getRequest().getSession(false);
                    String path=context.getRequest().getServletPath();
                    if (session!=null && session.getAttribute("identity")!=null &&
                        (path.startsWith("/swagger-ui") || path.startsWith("/v3/api-docs"))) {
                        try { customers.current(session); }
                        catch (ResponseStatusException expired) {
                            return new org.springframework.security.authorization.AuthorizationDecision(false);
                        }
                    }
                    return new org.springframework.security.authorization.AuthorizationDecision(
                        session!=null && session.getAttribute("identity")!=null &&
                        auth.get().isAuthenticated() && !(auth.get() instanceof org.springframework.security.authentication.AnonymousAuthenticationToken));
                }))
            .headers(h -> h.addHeaderWriter((request,response)->{
                String policy="default-src 'self'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'; script-src 'self'";
                if (env.matchesProfiles("local") && request.getServletPath().equals("/swagger-ui/index.html"))
                    policy+="; img-src 'self' data:; style-src 'self' 'sha256-RL3ie0nH+Lzz2YNqQN83mnU0J1ot4QL7b99vMdIX99w='";
                response.setHeader("Content-Security-Policy",policy);
                response.setHeader("Referrer-Policy","no-referrer");
                response.setHeader("Permissions-Policy","camera=(), microphone=(), geolocation=()");
            }))
            .formLogin(f -> f.loginPage("/").loginProcessingUrl("/login")
                .failureHandler((req,res,ex)->res.setStatus(401)).successHandler((req,res,auth) -> {
                customers.signedIn(auth.getName());
                mfa.primary(req.getSession(),auth.getName(),"Password");
                if("application/json".equals(req.getHeader("Accept"))) {
                    // Spring Security replaces the anonymous CSRF token on authentication.
                    var csrf=(CsrfToken)req.getAttribute(CsrfToken.class.getName());
                    res.setContentType("application/json");
                    mapper.writeValue(res.getOutputStream(),Api.sessionState(csrf,req.getSession(),env));
                } else res.setStatus(204);
            }))
            .logout(l -> l.deleteCookies("CRESTSESSION").logoutSuccessHandler((req,res,auth)->{
                if("application/json".equals(req.getHeader("Accept"))) res.setStatus(204);
                else res.sendRedirect("/");
            }))
            .exceptionHandling(e -> e.defaultAuthenticationEntryPointFor(
                (req,res,ex) -> res.sendError(401), req -> req.getRequestURI().startsWith("/api/")));
        if (env.matchesProfiles("google")) {
            var google=new OidcUserService();
            // Use the verified ID token directly when it already supplies our identity claims.
            google.setRetrieveUserInfo(request->request.getIdToken().getEmail()==null ||
                request.getIdToken().getEmailVerified()==null);
            http.oauth2Login(o -> o.loginPage("/").userInfoEndpoint(info->info.oidcUserService(google))
                .failureHandler((req,res,ex)->res.sendRedirect("/?error="+GoogleFailure.reason(ex)))
                .successHandler((req,res,auth) -> {
                try {
                    mfa.primary(req.getSession(),customers.google((OidcUser)auth.getPrincipal()),"Google");
                    res.sendRedirect("/");
                } catch (ResponseStatusException conflict) {
                    req.getSession().invalidate();
                    res.sendRedirect("/?error="+(conflict.getStatusCode().value()==409?"account":"email"));
                }
            }));
        }
        return http.build();
    }
}
