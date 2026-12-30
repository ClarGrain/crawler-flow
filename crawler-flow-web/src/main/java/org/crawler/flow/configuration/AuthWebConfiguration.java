package org.crawler.flow.configuration;
import org.crawler.flow.security.AuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.*;
@Configuration
public class AuthWebConfiguration implements WebMvcConfigurer {
    private final AuthInterceptor authInterceptor;
    public AuthWebConfiguration(AuthInterceptor authInterceptor){this.authInterceptor=authInterceptor;}
    @Override public void addInterceptors(InterceptorRegistry registry){
        registry.addInterceptor(authInterceptor).addPathPatterns("/**");
    }
}
