package crest;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.*;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Loopback-only OIDC fixture. No real Google requests or credentials. */
final class GoogleStub {
    static HttpServer server;
    static volatile String nonce;

    static void configure(DynamicPropertyRegistry props) throws Exception {
        var key=new RSAKeyGenerator(2048).keyID("test").generate();
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/keys",e->send(e,200,"{\"keys\":["+key.toPublicJWK().toJSONString()+"]}"));
        server.createContext("/token",e->{
            var form=new String(e.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            if(form.contains("code=reject")) {
                send(e,401,"{\"error\":\"invalid_client\",\"error_description\":\"private details\"}");
                return;
            }
            var now=Instant.now();
            var claims=new JWTClaimsSet.Builder().subject("test-google-subject").audience("test-client")
                .issuer("https://accounts.google.com").issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300)))
                .claim("email","callback@example.test").claim("email_verified",true).claim("nonce",nonce).build();
            var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(),claims);
            try {jwt.sign(new RSASSASigner(key));} catch(JOSEException error) {throw new IOException(error);}
            send(e,200,"{\"token_type\":\"Bearer\",\"access_token\":\"test-access\",\"expires_in\":300,\"id_token\":\""+jwt.serialize()+"\"}");
        });
        server.createContext("/userinfo",e->send(e,503,"{}"));
        server.start();
        String base="http://127.0.0.1:"+server.getAddress().getPort();
        props.add("GOOGLE_CLIENT_ID",()->"test-client");
        props.add("GOOGLE_CLIENT_SECRET",()->"test-secret");
        String prefix="spring.security.oauth2.client.provider.google.";
        props.add(prefix+"authorization-uri",()->base+"/auth");
        props.add(prefix+"token-uri",()->base+"/token");
        props.add(prefix+"jwk-set-uri",()->base+"/keys");
        props.add(prefix+"user-info-uri",()->base+"/userinfo");
    }
    private static void send(HttpExchange e,int status,String body) throws IOException {
        try(e) {
            byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
            e.getResponseHeaders().set("Content-Type","application/json");
            e.sendResponseHeaders(status,bytes.length);
            e.getResponseBody().write(bytes);
        }
    }
}
