package crest;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import jakarta.servlet.http.HttpSession;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ActivitySearch {
    enum Direction { ALL, IN, OUT }
    record Filter(String query,LocalDate from,LocalDate to,Direction direction,int page) {}
    record Results(List<Ledger.Entry> items,boolean more) {}
    private final NamedParameterJdbcTemplate db;
    private final Customers customers;
    ActivitySearch(NamedParameterJdbcTemplate db,Customers customers) {
        this.db=db;
        this.customers=customers;
    }

    @PostMapping("/api/activity/search")
    @Transactional(readOnly=true)
    public Results search(HttpSession session,@RequestBody Filter filter) {
        var member=customers.current(session);
        if(member.admin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String text=Objects.requireNonNullElse(filter.query(),"").strip();
        if(filter.page()<0 || filter.page()>1000000 || text.length()>100 || text.indexOf('\0')>=0
            || !valid(filter.from()) || !valid(filter.to())
            || (filter.from()!=null && filter.to()!=null && filter.from().isAfter(filter.to())))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Check your dates and search text.");

        StringBuilder sql=new StringBuilder(
            "select id,party,paise,note,created_at from account_activity where account=:account");
        Map<String,Object> params=new HashMap<>();
        params.put("account",member.account());
        if(!text.isEmpty()) {
            sql.append("""
                 and (strpos(lower(party),:q)>0 or strpos(lower(note),:q)>0
                      or strpos(cast(id as text),:q)>0)
                """);
            params.put("q",text.toLowerCase(Locale.ROOT));
        }
        if(filter.from()!=null) {
            sql.append(" and created_at>=:start");
            params.put("start",filter.from().atStartOfDay(CustomerTools.IST).toOffsetDateTime());
        }
        if(filter.to()!=null) {
            sql.append(" and created_at<:end");
            params.put("end",filter.to().plusDays(1).atStartOfDay(CustomerTools.IST).toOffsetDateTime());
        }
        if(filter.direction()!=null && filter.direction()!=Direction.ALL) {
            boolean positive=(filter.direction()==Direction.IN)!=member.teller();
            sql.append(positive?" and paise>0":" and paise<0");
        }
        sql.append(" order by created_at desc,id limit 21 offset :offset");
        params.put("offset",filter.page()*20);
        var rows=db.query(sql.toString(),params,Ledger.ENTRY_MAPPER);
        return new Results(rows.stream().limit(20).toList(),rows.size()>20);
    }

    private static boolean valid(LocalDate date) {
        return date==null || (date.getYear()>=1900 && date.getYear()<=9999);
    }
}
