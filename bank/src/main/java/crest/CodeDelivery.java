package crest;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.*;

interface CodeDelivery {
    class Unavailable extends RuntimeException {}
    void send(String address,Customers.Purpose purpose,String token);
}

@Service
class DeliveryClient implements CodeDelivery {
    private final RestClient client;
    private final SecretKeySpec key;
    private final byte mode;

    DeliveryClient(@Value("${DELIVERY_KEY}") String secret,Environment env) {
        if(secret.length()!=64) throw new IllegalArgumentException("Use a 32-byte hexadecimal delivery key");
        key=new SecretKeySpec(HexFormat.of().parseHex(secret),"AES");
        mode=(byte)(env.matchesProfiles("local")?(env.containsProperty("crest.test-recipient")?2:1):0);
        var transport=new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(20));
        client=RestClient.builder().requestFactory(transport).baseUrl("http://127.0.0.1:8089").build();
    }

    public void send(String address,Customers.Purpose purpose,String token) {
        try {
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,key);
            cipher.updateAAD(new byte[]{mode});
            byte[] message=(System.currentTimeMillis()+" "+address+" "+purpose+" "+token).getBytes(StandardCharsets.UTF_8);
            byte[] body=ByteBuffer.allocate(12+cipher.getOutputSize(message.length))
                .put(cipher.getIV()).put(cipher.doFinal(message)).array();
            var result=client.post().uri("/codes").contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(body).retrieve().toBodilessEntity();
            if(result.getStatusCode().value()!=204) throw new Unavailable();
        } catch(GeneralSecurityException | RestClientException failure) {
            throw new Unavailable();
        }
    }
}
