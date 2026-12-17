package crest;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;

@RestController
@SpringBootApplication
public class Assistant {
    public static void main(String[] args) { SpringApplication.run(Assistant.class,args); }
    private final String bearer,model;
    private final RestClient ollama,guide;
    private final Semaphore capacity=new Semaphore(1);
    record Result(String context,String source,boolean direct) {}

    Assistant(@Value("${ASSISTANT_KEY}") String key,@Value("${GUIDE_KEY}") String guideKey,
              @Value("${OLLAMA_MODEL:qwen2.5:0.5b}") String model) {
        if(key.length()<32 || guideKey.length()<32 || key.equals(guideKey))
            throw new IllegalArgumentException("Set separate assistant and guide keys");
        bearer="Bearer "+key;
        this.model=model;
        var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var factory=new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(35));
        ollama=RestClient.builder().baseUrl("http://127.0.0.1:11434").requestFactory(factory).build();
        var search=new JdkClientHttpRequestFactory(client);
        search.setReadTimeout(Duration.ofSeconds(4));
        guide=RestClient.builder().baseUrl("http://127.0.0.1:8090").requestFactory(search)
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+guideKey).build();
    }

    Result retrieve(String question) {
        return guide.post().uri("/search").contentType(new MediaType("text","plain",StandardCharsets.UTF_8))
            .body(question).retrieve().body(Result.class);
    }

    String answer(String question,boolean generate) {
        var result=retrieve(question);
        if(result==null || result.context().isBlank()) return "Try asking about transfers, your PIN, passwords, or account activity.";
        String context=result.context();
        if(!generate) return context;
        if(result.direct() || !context.contains("\n")) return result.source();
        if(!capacity.tryAcquire()) return selected(context,"\"BOTH\"");
        // Keep the single model slot occupied until inference actually ends, even on a slow cold start.
        var inference=CompletableFuture.supplyAsync(()->choose(context,question),
            command->Thread.startVirtualThread(command)).whenComplete((answer,error)->capacity.release());
        try {
            return selected(context,inference.get(2,TimeUnit.SECONDS));
        } catch(InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return selected(context,"\"BOTH\"");
        } catch(TimeoutException slow) {
            return selected(context,"\"BOTH\"");
        } catch(ExecutionException unavailable) {
            return "Guide only · Ollama unavailable\n"+context;
        }
    }

    String choose(String context,String question) {
        String choices="A: "+context.replace("\n","\nB: ");
        var response=ollama.post().uri("/api/chat").body(Map.of("model",model,"stream",false,"keep_alive","30s",
            "format",Map.of("type","string","enum",List.of("A","B","BOTH")),
            "options",Map.of("temperature",0,"num_predict",8,"num_ctx",1536,"num_thread",2),
            "messages",List.of(Map.of("role","system","content","Choose the guide passage that answers the question. Return A, B or BOTH if both are relevant.\n"+choices),
                Map.of("role","user","content",question)))).retrieve().body(JsonNode.class);
        return response.path("message").path("content").asText().strip();
    }

    // Only curated text can be displayed, even if the model ignores the schema.
    static String selected(String context,String choice) {
        String[] passages=context.split("\n",2);
        if(passages.length!=2) return context;
        return switch(choice) {
            case "\"A\"" -> "Guide · "+passages[0].replaceFirst(": ","\n");
            case "\"B\"" -> "Guide · "+passages[1].replaceFirst(": ","\n");
            case "\"BOTH\"" -> "Guide · "+passages[0].replaceFirst(": ","\n")+"\n\nGuide · "+passages[1].replaceFirst(": ","\n");
            default -> context;
        };
    }

    static Map<String,Object> tool(String name,String desc) {
        return Map.of("name",name,"description",desc,"inputSchema",Map.of("type","object",
            "properties",Map.of("question",Map.of("type","string","maxLength",500)),"required",List.of("question")));
    }

    @PostMapping("/mcp")
    ResponseEntity<?> rpc(@RequestHeader(value="Authorization",defaultValue="") String auth,
                          @RequestHeader(value="Origin",required=false) String origin,@RequestBody JsonNode request) {
        if(origin!=null || !MessageDigest.isEqual(auth.getBytes(StandardCharsets.UTF_8),bearer.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(!request.path("jsonrpc").asText().equals("2.0") || !request.hasNonNull("method"))
            return ResponseEntity.badRequest().build();
        if(!request.hasNonNull("id")) return ResponseEntity.accepted().build();
        var params=request.path("params");
        Object result=switch(request.path("method").asText()) {
            case "initialize" -> Map.of("protocolVersion","2025-06-18","capabilities",Map.of("tools",Map.of()),
                "serverInfo",Map.of("name","crest-guide","version","1.0"));
            case "ping" -> Map.of();
            case "tools/list" -> Map.of("tools",List.of(tool("search_guide","Search Crest policies"),tool("ask_guide","Ask Ollama using Crest policies")));
            case "tools/call" -> {
                String question=params.path("arguments").path("question").asText("").strip();
                String name=params.path("name").asText();
                if(question.isEmpty() || question.length()>500 || !Set.of("ask_guide","search_guide").contains(name)) yield null;
                yield Map.of("content",List.of(Map.of("type","text","text",answer(question,name.equals("ask_guide")))));
            }
            default -> null;
        };
        boolean invalid=request.path("method").asText().equals("tools/call");
        return ResponseEntity.ok(Map.of("jsonrpc","2.0","id",request.get("id"),result==null?"error":"result",
            result==null?Map.of("code",invalid?-32602:-32601,"message",invalid?"Invalid parameters":"Method not found"):result));
    }
}
