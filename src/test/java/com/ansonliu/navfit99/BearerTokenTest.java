package com.ansonliu.navfit99;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class BearerTokenTest {
    @Test
    public void distinguishesAnonymousRequestsFromInvalidCredentials() {
        assertNull(Api.bearerToken(null));
        assertEquals("AB234", Api.bearerToken(Collections.singletonList("bearer AB234")));
        for (String input : Arrays.asList("", "Bearer ", "Basic ABC", "Bearer A B")) {
            try {
                Api.bearerToken(Collections.singletonList(input));
                fail("expected invalid credentials");
            } catch (Api.Error ex) {
                assertEquals(401, ex.status);
            }
        }
        try {
            Api.bearerToken(Arrays.asList("Bearer A", "Bearer B"));
            fail("multiple authorization headers must fail");
        } catch (Api.Error ex) {
            assertEquals(401, ex.status);
        }
    }
}
