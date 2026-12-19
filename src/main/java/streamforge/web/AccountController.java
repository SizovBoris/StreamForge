package streamforge.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import streamforge.auth.Accounts;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api")
public class AccountController {

    private final Accounts accounts;
    private final HttpSessionSecurityContextRepository sessions;
    private long window;
    private int requests;

    public record Form(
            @Size(max = 64) @Pattern(regexp = "[^\\p{Cntrl}]*") String username,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Email @Size(max = 254) String email) {

        @Override
        public String toString() {
            return "AccountForm";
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
    @ResponseStatus(HttpStatus.CREATED)
    public void register(@Valid @RequestBody Form form, HttpServletRequest request, HttpServletResponse response) {

        limit();
        if (form.username() == null || form.username().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String id = accounts.register(form.username(), form.email(), form.password());
        signIn(id, request, response);
    }

    @PostMapping("/login")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void login(@Valid @RequestBody Form form, HttpServletRequest request, HttpServletResponse response) {

        limit();
        signIn(accounts.authenticate(form.email(), form.password()), request, response);
    }

    private void signIn(String id, HttpServletRequest request, HttpServletResponse response) {

        if (request.getSession(false) != null) {
            request.getSession().invalidate();
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(id, null, List.of()));
        sessions.saveContext(context, request, response);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        request.getSession().invalidate();
        SecurityContextHolder.clearContext();
    }

    @GetMapping("/me")
    public Accounts.Member me(Principal principal) {
        return accounts.member(principal.getName());
    }
}
