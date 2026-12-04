package me.firestone82.solaxmanager.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The dashboard is a single page application: its client side routes ({@code /stats},
 * {@code /settings}) have to be answered with {@code index.html} on a reload.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/").setViewName("forward:/index.html");
        registry.addViewController("/{path:^(?!api|actuator|assets)[a-z-]+}").setViewName("forward:/index.html");
    }
}
