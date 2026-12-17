package crest;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.*;

@Service
class AlertPriority {
    record Signals(long amount,int recent,boolean overdue) {}
    record Row(@JsonUnwrapped Wallet.Alert alert,String priority) {}
    private final RestClient client;

    AlertPriority(@Value("${TRIAGE_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated triage key");
        var transport=new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(3));
        client=RestClient.builder().requestFactory(transport).baseUrl("http://127.0.0.1:8092")
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+key).build();
    }

    List<Row> annotate(List<Wallet.Alert> alerts) {
        var cutoff=Instant.now().minus(Duration.ofHours(24));
        var signals=alerts.stream().filter(a->a.reviewed()==null)
            .map(a->new Signals(a.amount(),a.recent(),a.date().isBefore(cutoff))).toList();
        String[] labels=null;
        if(!signals.isEmpty()) {
            try {
                labels=client.post().uri("/priorities").body(signals).retrieve().body(String[].class);
                if(labels!=null && labels.length!=signals.size()) labels=null;
            } catch(RestClientException unavailable) {
                // The original alerts and review actions remain available without prioritization.
            }
        }
        var result=new ArrayList<Row>();
        int index=0;
        for(var alert:alerts)
            result.add(new Row(alert,alert.reviewed()!=null || labels==null ? null : labels[index++]));
        return result;
    }
}
