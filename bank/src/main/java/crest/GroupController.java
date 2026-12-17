package crest;

import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/groups")
class GroupController {
    record Create(String title,List<String> people) {}
    record Cost(int revision,String label,int payer,long amount,int[] weights) {}
    record Step(int debtor,int creditor,long amount) {}
    record View(GroupStore.Book book,Step[] steps) {}
    private final Customers customers;
    private final GroupStore store;
    private final RestClient split,netting;

    GroupController(Customers customers,GroupStore store,@Value("${SPLIT_KEY}") String splitKey,
                    @Value("${NETTING_KEY}") String nettingKey) {
        this.customers=customers;this.store=store;
        split=client(8098,splitKey);netting=client(8099,nettingKey);
    }
    private static RestClient client(int port,String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set dedicated split and netting keys");
        var transport=new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().baseUrl("http://127.0.0.1:"+port).requestFactory(transport)
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+key).build();
    }
    private UUID owner(HttpSession session) {
        var user=customers.current(session);
        if(user.admin() || user.teller()) throw new ResponseStatusException(FORBIDDEN);
        return user.account();
    }
    @GetMapping
    List<GroupStore.Summary> list(HttpSession session) { return store.list(owner(session)); }
    @PostMapping
    Map<String,UUID> create(HttpSession session,@RequestBody Create input) {
        return Map.of("id",store.create(owner(session),input.title,input.people));
    }
    Step[] steps(long[] balances) {
        if(Arrays.stream(balances).allMatch(b->b==0)) return new Step[0];
        try {
            return netting.post().uri("/settle").body(balances).retrieve().body(Step[].class);
        } catch(RestClientException unavailable) {
            return null;
        }
    }
    @GetMapping("/{id}")
    View view(HttpSession session,@PathVariable UUID id) {
        var book=store.read(owner(session),id);
        return new View(book,steps(book.balances()));
    }
    long[] allocate(long amount,int[] weights) {
        try {
            var parts=split.post().uri("/allocate").body(Map.of("amount",amount,"weights",weights))
                .retrieve().body(long[].class);
            if(parts==null || parts.length!=weights.length || Arrays.stream(parts).anyMatch(v->v<0 || v>amount)
                || Arrays.stream(parts).sum()!=amount) throw new ResponseStatusException(BAD_GATEWAY);
            return parts;
        } catch(RestClientException unavailable) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Split unavailable. No expense was saved.");
        }
    }
    @PostMapping("/{id}/expense")
    void expense(HttpSession session,@PathVariable UUID id,@RequestBody Cost input) {
        var user=owner(session);
        var weights=input.weights;
        GroupStore.label(input.label,48);
        if(weights==null || weights.length<2 || weights.length>12 || input.payer<0 || input.payer>=weights.length ||
            input.amount<1 || input.amount>100000000 || Arrays.stream(weights).anyMatch(w->w<0 || w>100) ||
            Arrays.stream(weights).sum()==0) throw new ResponseStatusException(BAD_REQUEST,"Check the amount and shares.");
        store.expense(user,id,input,allocate(input.amount,weights));
    }
    @PostMapping("/{id}/repay")
    void repay(HttpSession session,@PathVariable UUID id,@RequestParam int revision,@RequestBody Step step) {
        store.repay(owner(session),id,revision,step);
    }
    @PostMapping("/{id}/undo")
    void undo(HttpSession session,@PathVariable UUID id,@RequestParam int revision) {
        store.undo(owner(session),id,revision);
    }
    @PostMapping("/{id}/remove")
    void remove(HttpSession session,@PathVariable UUID id,@RequestParam int revision) {
        store.remove(owner(session),id,revision);
    }
}
