package streamforge.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import streamforge.auth.Accounts;

import java.security.Principal;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class AccountController {

    private final Accounts accounts;
    private final HttpSessionSecurityContextRepository sessions;
    private long window;
    private int requests;

    public record Form(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_]{3,32}") String username,
            @NotBlank @Size(min = 12, max = 128) String password,
            @Email @Size(max = 254) String email) {

        String name() {
            return username.toLowerCase(Locale.ROOT);
        }

        @Override
        public String toString() {
            return "AccountForm";
        }
    }

    public record Verification(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
                               @NotBlank @Size(min = 12, max = 128) String password) {

        @Override
        public String toString() {
            return "Verification";
        }
    }

    public AccountController(Accounts accounts, HttpSessionSecurityContextRepository sessions) {
        this.accounts = accounts;
        this.sessions = sessions;
    }

    private synchronized void limit() {

        long minute = System.currentTimeMillis() / 60_000;
        if (window != minute) {
            requests = 0;
            window = minute;
        }
        if (++requests > 60) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void register(@Valid @RequestBody Form form) {

        limit();
        if (form.email() == null || !form.email().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        accounts.register(form.name(), form.email(), form.password());
    }

    @PostMapping("/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void resend(@Valid @RequestBody Form form) {
        limit();
        accounts.resend(form.name(), form.password());
    }

    @PostMapping("/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verify(@Valid @RequestBody Verification form) {
        limit();
        accounts.verify(form.token(), form.password());
    }

    @PostMapping("/login")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void login(@Valid @RequestBody Form form, HttpServletRequest request, HttpServletResponse response) {

        limit();
        accounts.authenticate(form.name(), form.password(), true);
        if (request.getSession(false) != null) {
            request.getSession().invalidate();
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(form.name(), null, List.of()));
        sessions.saveContext(context, request, response);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        request.getSession().invalidate();
        SecurityContextHolder.clearContext();
    }

    @GetMapping("/config")
    public Map<String, Boolean> config(@Value("${spring.mail.host}") String host) {
        return Map.of("localMail", host.equals("127.0.0.1"));
    }

    @GetMapping("/me")
    public Map<String, String> me(Principal principal) {
        return Map.of("username", principal.getName());
    }
}
