package crest;

import java.math.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
@RestController
public class Planning {
    public static void main(String[] args) { SpringApplication.run(Planning.class,args); }
    private final byte[] bearer;
    Planning(@Value("${PLANNING_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated planning key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }

    record Instalment(int month,long principal,long interest,long balance) {}

    @PostMapping("/schedule")
    List<Instalment> schedule(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,
            @RequestParam long paise,@RequestParam int basisPoints,@RequestParam int months) {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if(paise<100 || paise>10_000_000_000L || basisPoints<0 || basisPoints>12000 || months<1 || months>480)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);

        // Use cumulative amounts so rounding never compounds over a long tenure.
        var mc=MathContext.DECIMAL128;
        var growth=BigDecimal.ONE.add(BigDecimal.valueOf(basisPoints).divide(BigDecimal.valueOf(120000),mc));
        var factor=growth.pow(months,mc);
        var amount=BigDecimal.valueOf(paise);
        var unit=basisPoints==0 ? amount.divide(BigDecimal.valueOf(months),mc)
            : amount.divide(factor.subtract(BigDecimal.ONE),mc);
        var emi=basisPoints==0 ? unit : unit.multiply(factor).multiply(growth.subtract(BigDecimal.ONE));
        var rows=new ArrayList<Instalment>(months);
        long previous=0,previousInterest=0;
        BigDecimal power=BigDecimal.ONE;
        for(int i=1;i<=months;i++) {
            power=power.multiply(growth,mc);
            var elapsed=BigDecimal.valueOf(i);
            var share=basisPoints==0 ? elapsed : power.subtract(BigDecimal.ONE);
            var repaid=i==months ? amount : unit.multiply(share);
            long principal=repaid.setScale(0,RoundingMode.HALF_UP).longValueExact();
            long interest=emi.multiply(elapsed).subtract(repaid).setScale(0,RoundingMode.HALF_UP).longValueExact();
            rows.add(new Instalment(i,principal-previous,interest-previousInterest,paise-principal));
            previousInterest=interest;
            previous=principal;
        }
        return rows;
    }
}
