package crest;

import java.time.Duration;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class FrontendAssets implements WebMvcConfigurer {
    static final String[] SCRIPTS={
        "/webjars/react/18.3.1/umd/react.production.min.js",
        "/webjars/react-dom/18.3.1/umd/react-dom.production.min.js",
        "/webjars/htm/3.1.1/dist/htm.umd.js"
    };

    @Override public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // Only versioned library paths get long-lived caching. The app and API retain no-store.
        for(String script:SCRIPTS) {
            String directory=script.substring(0,script.lastIndexOf('/')+1);
            registry.addResourceHandler(directory+"*")
                .addResourceLocations("classpath:/META-INF/resources"+directory)
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
        }
    }
}
