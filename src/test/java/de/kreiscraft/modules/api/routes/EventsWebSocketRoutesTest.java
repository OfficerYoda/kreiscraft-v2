package de.kreiscraft.modules.api.routes;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.kreiscraft.modules.api.scene.SceneEvents;
import de.kreiscraft.testsupport.MockScheduler;
import io.javalin.websocket.WsContext;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.Test;

class EventsWebSocketRoutesTest {

    private static WsContext openClient() {
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        return mock(WsContext.class, withSettings().useConstructor("ev-" + UUID.randomUUID(), session));
    }

    @Test
    void broadcastSerializesMessageOnceForAllConnectedClients() throws Exception {
        ObjectMapper mapper = spy(new ObjectMapper());
        EventsWebSocketRoutes routes = new EventsWebSocketRoutes(
                mock(SceneEvents.class), new MockScheduler(), mapper, Logger.getLogger("test"));
        WsContext c1 = openClient();
        WsContext c2 = openClient();
        WsContext c3 = openClient();
        routes.addClient(c1);
        routes.addClient(c2);
        routes.addClient(c3);

        SceneEvents.Message message = new SceneEvents.Message(1, "death", "2026-12-20T10:00:00Z", Map.of("x", 1));
        routes.broadcast(message);

        String expected = mapper.writeValueAsString(message);
        // 1 call inside broadcast + 1 call above to build expected = 2 total
        verify(mapper, times(2)).writeValueAsString(any());
        verify(c1).send(expected);
        verify(c2).send(expected);
        verify(c3).send(expected);
    }
}
