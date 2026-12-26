package in.srinithamizh.oxyvault.schedule;

import in.srinithamizh.oxyvault.service.AccountSubscriptions;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class PostingTimerTest {
    @Test
    void onlyPollsDuringLiveSessions() {
        var worker = mock(PostingWorker.class);
        var clients = mock(AccountSubscriptions.class);
        var timer = new PostingTimer(worker, clients);
        when(clients.hasSubscribers()).thenReturn(false, true, false);
        timer.poll();
        verifyNoInteractions(worker);
        timer.poll();
        timer.poll();
        verify(worker).tick(any());
    }
}
