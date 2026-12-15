package com.tenderpocket.controllers;

import com.tenderpocket.cache.DataVersion;
import com.tenderpocket.cache.TenderListSnapshot;
import com.tenderpocket.models.Tender;
import com.tenderpocket.models.User;
import com.tenderpocket.repositories.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** Team Profiles and Work Summary: each executive's counts follow the tenders at once. */
class AuthControllerUsersTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private TenderListSnapshot tenderListSnapshot;

    @InjectMocks
    private AuthController authController;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        User exec = new User();
        exec.setUsername("exec1");
        exec.setRole("Tender Executive");
        when(userRepository.findAll()).thenReturn(List.of(exec));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "admin", null, Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void listHolds(String status) {
        Tender t = new Tender();
        t.setId("T1");
        t.setStatus(status);
        t.setMisExecutive("exec1");
        when(tenderListSnapshot.items(anyString())).thenReturn(List.of(new TenderListSnapshot.Item(t, 0, 0, status)));
    }

    private Map<?, ?> statsOfExec1() {
        Map<?, ?> body = (Map<?, ?>) authController.getUsers("Admin", null).getBody();
        Map<?, ?> user = (Map<?, ?>) ((List<?>) body.get("users")).get(0);
        return (Map<?, ?>) user.get("stats");
    }

    @Test
    void anExecutivesCountsFollowATenderChangeAtOnce() {
        listHolds("New");
        assertEquals(1, statsOfExec1().get("live"));

        // The tender is accepted: the next read shows it, without waiting five minutes.
        listHolds("Participating");
        DataVersion.tenderChanged("T1");
        Map<?, ?> after = statsOfExec1();
        assertEquals(0, after.get("live"));
        assertEquals(1, after.get("inProgress"));
    }
}
