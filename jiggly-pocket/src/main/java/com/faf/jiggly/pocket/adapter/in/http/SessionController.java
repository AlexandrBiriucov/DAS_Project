package com.faf.jiggly.pocket.adapter.in.http;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** "Where you're logged in", for every logged-in user (also admins): only their own logins. */
@RestController
@RequestMapping("/auth/sessions")
public class SessionController {

    private final UserSessions userSessions;

    public SessionController(UserSessions userSessions) {
        this.userSessions = userSessions;
    }

    @GetMapping
    public List<UserSessions.Login> list(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest request) {
        return userSessions.list(user.userId(), currentSessionId(request));
    }

    /** "Log out everywhere else": 204, also if there is no other login. */
    @DeleteMapping("/others")
    public ResponseEntity<Void> endOthers(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest request) {
        userSessions.endOthers(user.userId(), currentSessionId(request));
        return ResponseEntity.noContent().build();
    }

    /** 204; 404 for an unknown id or somebody else's; 409 for the current login (that is what logout is for). */
    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> end(@AuthenticationPrincipal AuthenticatedUser user,
                                                   @PathVariable String id, HttpServletRequest request) {
        if (UserSessions.publicId(currentSessionId(request)).equals(id)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "This is your current login. Log out instead"));
        }
        return userSessions.end(user.userId(), id)
                ? ResponseEntity.noContent().build()
                : ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Not found"));
    }

    private static String currentSessionId(HttpServletRequest request) {
        return request.getSession(false).getId();   // there is one: the user is logged in
    }
}
