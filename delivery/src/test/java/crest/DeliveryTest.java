package crest;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class DeliveryTest {
    @TempDir Path dir;
    private final String key="ab".repeat(32),code="1".repeat(32);
    private SimpleMailMessage sent;
    private Delivery service(boolean local) {
        var env=new MockEnvironment();
        if(local) env.setActiveProfiles("local");
        return service(env);
    }
    private Delivery service(MockEnvironment env) {
        return new Delivery(key,env,new JavaMailSenderImpl(){
            @Override public void send(SimpleMailMessage message) {sent=message;}
        },"bank@example.test",dir.toString());
    }
    private byte[] envelope(boolean local,long time) throws Exception {
        return envelope((byte)(local?1:0),time,"recipient@example.test");
    }
    private byte[] envelope(byte mode,long time,String recipient) throws Exception {
        var cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(HexFormat.of().parseHex(key),"AES"));
        cipher.updateAAD(new byte[]{mode});
        var data=cipher.doFinal((time+" "+recipient+" PIN "+code).getBytes(StandardCharsets.UTF_8));
        return ByteBuffer.allocate(12+data.length).put(cipher.getIV()).put(data).array();
    }
    private int send(Delivery service,byte[] body) throws Exception {
        var request=new MockHttpServletRequest();
        request.setContent(body);
        return service.deliver(request).getStatusCode().value();
    }

    @Test void localDeliveryIsSingleUseAndNeverSentToSmtp() throws Exception {
        var service=service(true);
        var body=envelope(true,System.currentTimeMillis());
        assertEquals(204,send(service,body));
        assertEquals(403,send(service,body));
        assertEquals(403,send(service(false),body));
        assertNull(sent);
        assertEquals("recipient@example.test PIN "+code+"\n",Files.readString(dir.resolve("mailbox.txt")));
    }

    @Test void rejectsTamperedAndStaleRequests() throws Exception {
        var service=service(true);
        var body=envelope(true,System.currentTimeMillis());
        body[16]^=1;
        assertEquals(403,send(service,body));
        assertEquals(403,send(service,envelope(true,System.currentTimeMillis()-70000)));
        assertFalse(Files.exists(dir.resolve("mailbox.txt")));
    }

    @Test void desktopSmtpOnlySendsToTheChosenAddressAndRejectsOtherModes() throws Exception {
        var env=new MockEnvironment().withProperty("CREST_TEST_RECIPIENT","recipient@example.test");
        env.setActiveProfiles("local");
        var delivery=service(env);
        long now=System.currentTimeMillis();
        assertEquals(403,send(delivery,envelope(true,now)));
        assertEquals(403,send(delivery,envelope(false,now)));
        assertEquals(403,send(delivery,envelope((byte)2,now,"other@example.test")));
        assertNull(sent);
        var body=envelope((byte)2,now,"recipient@example.test");
        assertEquals(204,send(delivery,body));
        assertEquals(403,send(delivery,body));
        assertArrayEquals(new String[]{"recipient@example.test"},sent.getTo());
        assertFalse(Files.exists(dir.resolve("mailbox.txt")));
    }
    @Test void externalModeAddressesOnlyTheRecipient() throws Exception {
        assertEquals(204,send(service(false),envelope(false,System.currentTimeMillis())));
        assertArrayEquals(new String[]{"recipient@example.test"},sent.getTo());
        assertEquals("bank@example.test",sent.getFrom());
        assertTrue(sent.getText().contains(code));
        assertFalse(Files.exists(dir.resolve("mailbox.txt")));
    }
}
