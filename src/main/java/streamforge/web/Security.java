package streamforge.web;

import streamforge.auth.Accounts;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

@Configuration
public class Security {

    @Bean
    PasswordEncoder encoder() {
        return new Pbkdf2PasswordEncoder("", 16, 600_000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
    }

    @Bean
    HttpSessionSecurityContextRepository sessions() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain chain(Accounts accounts, HttpSecurity http, HttpSessionSecurityContextRepository sessions) throws Exception {

        return http.securityContext(context -> context.securityContextRepository(sessions))
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .csrf(csrf -> csrf.disable())
                .addFilterBefore(new OriginFilter(accounts), UsernamePasswordAuthenticationFilter.class)
                .headers(headers -> headers.contentSecurityPolicy(policy -> policy.policyDirectives(
                        "default-src 'self'; media-src 'self' blob:; worker-src 'self' blob:; " +
                        "frame-ancestors 'none'; base-uri 'none'; object-src 'none'")))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/style.css", "/app.js", "/community.js", "/studio.js", "/studio.css", "/waves.svg", "/icon.svg",
                                "/hls.min.js", "/api/register", "/api/login", "/error").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/mod/**").hasAnyRole("ADMIN", "MODERATOR")
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                        (request, response, exception) -> response.setStatus(401)))
                .build();
    }

    // Same-origin API only. Cross-origin forms cannot attach the mandatory custom header.
    private static class OriginFilter extends OncePerRequestFilter {

        private final Accounts accounts;

        OriginFilter(Accounts accounts) {
            this.accounts = accounts;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain chain) throws IOException, ServletException {

            String host = request.getHeader("Host");
            String origin = request.getHeader("Origin");
            if (host == null || !Set.of("localhost:8787", "127.0.0.1:8787").contains(host) ||
                    (origin != null && !origin.equals("http://" + host)) ||
                    (!request.getMethod().equals("GET") && !"1".equals(request.getHeader("X-StreamForge")))) {
                response.setStatus(403);
                return;
            }

            if (request.getRequestURI().matches("/api/(register|login)") &&
                    (request.getContentLengthLong() < 0 || request.getContentLengthLong() > 4096)) {
                response.setStatus(413);
                return;
            }
            if (request.getMethod().equals("PUT") &&
                    (request.getContentLengthLong() < 0 || request.getContentLengthLong() > 6 * 1024 * 1024)
                    && request.getRequestURI().matches("/api/(channels/me|videos/[^/]+/details)")) {
                response.setStatus(413);
                return;
            }
            response.setHeader("Cross-Origin-Resource-Policy", "same-origin");
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null) {
                var member = accounts.member(authentication.getName());
                if (member == null || member.blocked()) {
                    SecurityContextHolder.clearContext();
                    if (request.getSession(false) != null) {
                        request.getSession().invalidate();
                    }
                }
                else {
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            member.id(), null, AuthorityUtils.createAuthorityList("ROLE_" + member.role())));
                    SecurityContextHolder.setContext(context);
                }
            }
            chain.doFilter(request, response);
        }
    }
}
