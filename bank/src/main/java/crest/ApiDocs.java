package crest;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.parameters.RequestBody;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.*;

@Configuration
@Profile("local")
class ApiDocs {
    // Spring MVC binds @RequestParam from both URLs and forms. Document only body fields for POSTs.
    @Bean OpenApiCustomizer formBodies() {
        return api->api.getPaths().values().forEach(path->{
            var post=path.getPost();
            if (post==null || post.getParameters()==null || post.getRequestBody()!=null) return;
            var fields=new ObjectSchema();
            post.getParameters().removeIf(p->{
                if (!"query".equals(p.getIn())) return false;
                fields.addProperty(p.getName(),p.getSchema());
                if (Boolean.TRUE.equals(p.getRequired())) fields.addRequiredItem(p.getName());
                return true;
            });
            if (fields.getProperties()!=null)
                post.setRequestBody(new RequestBody().required(fields.getRequired()!=null)
                    .content(new Content().addMediaType("application/x-www-form-urlencoded",new MediaType().schema(fields))));
        });
    }

    @Bean OpenAPI crestApi() {
        return new OpenAPI().info(new Info().title("Crest Bank API").version("1.0")
            .description("Local INR simulation. Sign in through the dashboard first. GET requests can be tried here. "
                +"POST requests require the X-CSRF-TOKEN header from /api/csrf. "
                +"Send form fields in the body, never in URLs. Monetary responses use paise."));
    }
}
