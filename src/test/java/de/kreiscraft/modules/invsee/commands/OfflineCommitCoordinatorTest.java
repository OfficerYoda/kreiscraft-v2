package de.kreiscraft.modules.invsee.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.kreiscraft.core.message.MessageService;
import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.platform.OfflineCommitResult;
import de.kreiscraft.platform.OfflinePlayerEditSession;
import de.kreiscraft.platform.SlottedItem;
import de.kreiscraft.platform.StagedOfflineWrite;
import de.kreiscraft.shared.inventory.OfflineInventoryCommittedEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;

class OfflineCommitCoordinatorTest {

    private ServerMock server;
    private PluginMock plugin;
    private MessageService messages;
    private OfflinePlayerEditSession session;
    private DeferredScheduler scheduler;
    private PlayerMock viewer;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        messages = mock(MessageService.class);
        session = mock(OfflinePlayerEditSession.class);
        scheduler = new DeferredScheduler();
        viewer = server.addPlayer("viewer");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void commit_stagesAsyncSnapshotsInputAndCommitsOnMainThread() throws IOException {
        UUID targetId = UUID.randomUUID();
        SlottedItem diamond = new SlottedItem(0, new ItemStack(Material.DIAMOND, 2));
        SlottedItem pearl = new SlottedItem(1, new ItemStack(Material.ENDER_PEARL, 4));
        List<SlottedItem> mutableInventory = new ArrayList<>(List.of(diamond));
        List<SlottedItem> mutableEnder = new ArrayList<>(List.of(pearl));
        StagedOfflineWrite staged =
                new StagedOfflineWrite(Path.of("a"), Path.of("b"), new byte[] {1});
        when(session.stage(eq(List.of(diamond)), eq(List.of(pearl)))).thenReturn(staged);
        when(session.commit(eq(staged), any())).thenReturn(OfflineCommitResult.COMMITTED);
        CommitObserver observer = new CommitObserver();
        server.getPluginManager().registerEvents(observer, plugin);

        OfflineCommitCoordinator.commit(
                viewer,
                targetId,
                "ghost",
                session,
                mutableInventory,
                mutableEnder,
                messages,
                scheduler,
                server);
        mutableInventory.clear();
        mutableEnder.clear();

        // Nothing runs synchronously on the calling thread.
        assertThat(scheduler.asyncTasks).hasSize(1);
        assertThat(scheduler.mainTasks).isEmpty();
        verify(session, never()).stage(any(), any());
        verify(session, never()).commit(any(), any());

        // Async turn stages only; commit, event, and messages wait for the main-thread turn.
        scheduler.runNextAsync();
        verify(session).stage(List.of(diamond), List.of(pearl));
        verify(session, never()).commit(any(), any());
        verify(messages, never()).send(any(), any(), any(Object[].class));
        assertThat(observer.events).isEmpty();
        assertThat(scheduler.mainTasks).hasSize(1);

        // Main-thread turn commits, fires event, and notifies viewer.
        scheduler.runNextMain();
        verify(session).commit(eq(staged), any());
        verify(messages).send(viewer, "invsee.saved", "player", "ghost");
        assertThat(observer.events)
                .singleElement()
                .satisfies(
                        event -> {
                            assertThat(event.playerId()).isEqualTo(targetId);
                            assertThat(event.snapshot().inventory()).containsExactly(diamond);
                            assertThat(event.snapshot().enderItems()).containsExactly(pearl);
                        });
    }

    @Test
    void commit_stageFailure_sendsWriteErrorOnMainThreadAndNeverCommits() throws IOException {
        UUID targetId = UUID.randomUUID();
        when(session.stage(any(), any())).thenThrow(new IOException("disk full"));

        OfflineCommitCoordinator.commit(
                viewer,
                targetId,
                "ghost",
                session,
                List.of(),
                List.of(),
                messages,
                scheduler,
                server);

        scheduler.runNextAsync();
        verify(messages, never()).send(any(), any());
        verify(session, never()).commit(any(), any());
        assertThat(scheduler.mainTasks).hasSize(1);

        scheduler.runNextMain();
        verify(messages).send(viewer, "invsee.write-error");
        verify(session, never()).commit(any(), any());
    }

    @Test
    void commit_commitFailure_sendsWriteErrorOnMainWithoutEvent() throws IOException {
        UUID targetId = UUID.randomUUID();
        StagedOfflineWrite staged =
                new StagedOfflineWrite(Path.of("a"), Path.of("b"), new byte[] {1});
        when(session.stage(any(), any())).thenReturn(staged);
        when(session.commit(eq(staged), any())).thenThrow(new IOException("atomic move failed"));
        CommitObserver observer = new CommitObserver();
        server.getPluginManager().registerEvents(observer, plugin);

        OfflineCommitCoordinator.commit(
                viewer,
                targetId,
                "ghost",
                session,
                List.of(),
                List.of(),
                messages,
                scheduler,
                server);

        scheduler.runNextAsync();
        scheduler.runNextMain();

        verify(messages).send(viewer, "invsee.write-error");
        assertThat(observer.events).isEmpty();
    }

    static final class DeferredScheduler implements Scheduler {

        final Queue<Runnable> asyncTasks = new ArrayDeque<>();
        final Queue<Runnable> mainTasks = new ArrayDeque<>();

        @Override
        public Task runOnMain(Runnable task) {
            mainTasks.add(task);
            return noopTask();
        }

        @Override
        public Task runAsync(Runnable task) {
            asyncTasks.add(task);
            return noopTask();
        }

        @Override
        public Task runLater(Duration delay, Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Task runRepeating(Duration delay, Duration period, Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isMainThread() {
            return true;
        }

        void runNextAsync() {
            Runnable task = asyncTasks.poll();
            assertThat(task).as("expected queued async task").isNotNull();
            task.run();
        }

        void runNextMain() {
            Runnable task = mainTasks.poll();
            assertThat(task).as("expected queued main task").isNotNull();
            task.run();
        }

        private static Task noopTask() {
            return new Task() {
                @Override
                public void cancel() {}

                @Override
                public boolean isCancelled() {
                    return false;
                }
            };
        }
    }

    public static final class CommitObserver implements Listener {

        final List<OfflineInventoryCommittedEvent> events = new ArrayList<>();

        @EventHandler
        public void onCommitted(OfflineInventoryCommittedEvent event) {
            events.add(event);
        }
    }
}
