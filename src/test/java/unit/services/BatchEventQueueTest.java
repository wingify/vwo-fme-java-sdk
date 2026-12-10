/**
 * Copyright 2024-2026 Wingify Software Pvt. Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package unit.services;

import com.wingify.WingifyBuilder;
import com.wingify.WingifyClient;
import com.wingify.constants.Constants;
import com.wingify.interfaces.networking.NetworkClientInterface;
import com.wingify.models.BatchEventData;
import com.wingify.models.request.EventArchData;
import com.wingify.models.request.EventArchPayload;
import com.wingify.models.user.RetryConfig;
import com.wingify.models.user.WingifyInitOptions;
import com.wingify.packages.network_layer.manager.NetworkManager;
import com.wingify.packages.network_layer.models.RequestModel;
import com.wingify.packages.network_layer.models.ResponseModel;
import com.wingify.services.BatchEventQueue;
import com.wingify.services.LoggerService;
import com.wingify.services.SettingsManager;
import com.wingify.utils.UsageStatsUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for default batching, the event queue, flushEvents, and shutdown.
 */
public class BatchEventQueueTest {

    private static final String SDK_KEY = "test-sdk-key";
    private static final Integer ACCOUNT_ID = 1234;
    private static final String MINIMAL_SETTINGS = "{\"accountId\":1234,\"sdkKey\":\"test-sdk-key\",\"campaigns\":[],\"features\":[]}";

    private LoggerService loggerService;
    private SettingsManager settingsManager;
    private RecordingNetworkClient recordingClient;
    private final List<BatchEventQueue> createdQueues = new ArrayList<>();

    /**
     * Wires a fresh logger, settings manager, and fake network client before each test,
     * so no real HTTP calls are made.
     */
    @BeforeEach
    public void setUp() {
        // Drop work left on the shared pool by earlier test classes before the fake client is attached
        shutdownNetworkPool();

        // Logger and settings manager shared by the queue and builder
        loggerService = new LoggerService(new HashMap<>());
        WingifyInitOptions options = baseOptions();
        settingsManager = new SettingsManager(options, loggerService);

        // Swap the real HTTP client for one that records requests; turn off retries for speed
        recordingClient = new RecordingNetworkClient(200);
        NetworkManager networkManager = NetworkManager.getInstance();
        networkManager.setLoggerService(loggerService);
        networkManager.configureThreadPool(null);
        networkManager.setRetryConfig(new RetryConfig(false, 1, 1, 2));
        networkManager.attachClient(recordingClient);
    }

    /**
     * Stops timers and the shared network pool so one test cannot post into the next.
     */
    @AfterEach
    public void tearDown() {
        for (BatchEventQueue queue : createdQueues) {
            queue.close();
        }
        createdQueues.clear();
        shutdownNetworkPool();
    }

    /**
     * Checks that a queue is created with the default 100 events / 3 seconds when
     * no batch options are passed.
     */
    @Test
    @DisplayName("initBatching creates a default queue")
    public void defaultInitCreatesQueue() {
        WingifyBuilder builder = builderWith(baseOptions());
        builder.initBatching();
        remember(builder);

        // Queue exists and options hold the defaults
        assertNotNull(builder.getBatchEventQueue());
        assertEquals(Constants.DEFAULT_EVENTS_PER_REQUEST, builder.options.getBatchEventData().getEventsPerRequest());
        assertEquals(Constants.DEFAULT_REQUEST_TIME_INTERVAL, builder.options.getBatchEventData().getRequestTimeInterval());
    }

    /**
     * Checks that isBatchingDisabled stops the queue from being created.
     */
    @Test
    @DisplayName("isBatchingDisabled skips queue creation")
    public void isBatchingDisabledSkipsQueue() {
        WingifyInitOptions options = baseOptions();
        options.setIsBatchingDisabled(true);
        WingifyBuilder builder = builderWith(options);
        builder.initBatching();
        remember(builder);

        assertNull(builder.getBatchEventQueue());
    }

    /**
     * Checks that configuring a gateway service turns SDK batching off.
     */
    @Test
    @DisplayName("gateway service skips SDK batching")
    public void gatewaySkipsQueue() {
        // Point the SDK at a gateway
        WingifyInitOptions options = baseOptions();
        Map<String, Object> gatewayService = new HashMap<>();
        gatewayService.put("url", "https://gateway.example.com");
        options.setGatewayService(gatewayService);

        WingifyBuilder builder = builderWith(options);
        builder.initBatching();
        remember(builder);

        assertNull(builder.getBatchEventQueue());
    }

    /**
     * Checks that a user value overrides the default while missing values keep the default.
     */
    @Test
    @DisplayName("user batchEventData overlays the defaults")
    public void userBatchSettingsOverlayDefaults() {
        // Only eventsPerRequest is customised
        WingifyInitOptions options = baseOptions();
        BatchEventData batchEventData = new BatchEventData();
        batchEventData.setEventsPerRequest(25);
        options.setBatchEventData(batchEventData);

        WingifyBuilder builder = builderWith(options);
        builder.initBatching();
        remember(builder);

        // Custom size is used; interval stays at the default
        assertEquals(25, builder.options.getBatchEventData().getEventsPerRequest());
        assertEquals(Constants.DEFAULT_REQUEST_TIME_INTERVAL, builder.options.getBatchEventData().getRequestTimeInterval());
    }

    /**
     * Checks that reaching eventsPerRequest sends one batch of that size right away.
     *
     * @throws Exception If waiting for the request is interrupted.
     */
    @Test
    @DisplayName("reaching eventsPerRequest flushes that many events")
    public void sizeFlushSendsEventsPerRequest() throws Exception {
        // Two events fill a queue sized for two; the timer is long so it cannot fire first
        BatchEventQueue queue = newQueue(2, 30);
        queue.enqueue(new EventArchPayload());
        queue.enqueue(new EventArchPayload());

        assertTrue(recordingClient.awaitPosts(1, 2, TimeUnit.SECONDS));
        assertEquals(2, recordingClient.eventCountOf(0));
    }

    /**
     * Checks that the scheduled flush sends queued events and does not re-arm on an empty queue.
     *
     * @throws Exception If waiting for the request is interrupted.
     */
    @Test
    @DisplayName("timer flush sends queued events and stops when empty")
    public void timerFlushSendsAndStopsWhenEmpty() throws Exception {
        // One event with a 1 second interval: the first enqueue should schedule a flush
        BatchEventQueue queue = newQueue(100, 1);
        queue.enqueue(new EventArchPayload());
        assertTrue(queue.isFlushScheduled());

        // After the timer fires, the queue is empty and nothing is scheduled
        assertTrue(recordingClient.awaitPosts(1, 3, TimeUnit.SECONDS));
        Thread.sleep(50);
        assertFalse(queue.isFlushScheduled());
        assertTrue(queue.getBatchQueue().isEmpty());
    }

    /**
     * Checks that flushEvents uses the builder's queue and blocks until the send finishes.
     */
    @Test
    @DisplayName("flushEvents waits for the send and uses the builder queue")
    public void flushEventsWaitsAndUsesBuilderQueue() {
        // Slow down the fake server so we can tell whether flushEvents waited
        recordingClient.setDelayMs(150);
        WingifyBuilder builder = builderWith(baseOptions());
        builder.initBatching();
        remember(builder);
        builder.getBatchEventQueue().enqueue(new EventArchPayload());

        // Time the flush
        WingifyClient client = new WingifyClient(MINIMAL_SETTINGS, builder);
        long started = System.currentTimeMillis();
        assertTrue(client.flushEvents());
        long elapsed = System.currentTimeMillis() - started;

        // It waited for the slow send, sent once, and emptied the queue
        assertTrue(elapsed >= 150);
        assertEquals(1, recordingClient.posts.size());
        assertTrue(builder.getBatchEventQueue().getBatchQueue().isEmpty());
    }

    /**
     * Checks that flushEvents returns false and sends nothing when batching is off.
     */
    @Test
    @DisplayName("flushEvents returns false when batching is off")
    public void flushEventsReturnsFalseWhenBatchingOff() {
        WingifyInitOptions options = baseOptions();
        options.setIsBatchingDisabled(true);
        WingifyBuilder builder = builderWith(options);
        builder.initBatching();
        remember(builder);
        WingifyClient client = new WingifyClient(MINIMAL_SETTINGS, builder);

        assertFalse(client.flushEvents());
        assertEquals(0, recordingClient.posts.size());
    }

    /**
     * Checks that shutdown flushes and detaches the queue, and a second call does nothing.
     */
    @Test
    @DisplayName("shutdown is idempotent and nulls the queue")
    public void shutdownTwiceIsNoOp() {
        WingifyBuilder builder = builderWith(baseOptions());
        builder.initBatching();
        remember(builder);
        builder.getBatchEventQueue().enqueue(new EventArchPayload());
        WingifyClient client = new WingifyClient(MINIMAL_SETTINGS, builder);

        // First shutdown sends the queued event and removes the queue
        client.shutdown();
        assertNull(builder.getBatchEventQueue());
        assertEquals(1, recordingClient.posts.size());

        // Second shutdown sends nothing new
        client.shutdown();
        assertEquals(1, recordingClient.posts.size());
    }

    /**
     * Checks that shutdown ends the settings polling thread.
     *
     * @throws Exception If waiting for the thread is interrupted.
     */
    @Test
    @DisplayName("shutdown stops the settings polling loop")
    public void shutdownStopsPollingLoop() throws Exception {
        // Start polling with a long interval so the thread is sleeping
        WingifyInitOptions options = baseOptions();
        options.setPollInterval(60000);
        WingifyBuilder builder = builderWith(options);
        builder.initPolling();
        assertTrue(builder.isPollingThreadAlive());

        WingifyClient client = new WingifyClient(MINIMAL_SETTINGS, builder);
        client.shutdown();

        // Give the thread up to 2 seconds to notice and exit
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (builder.isPollingThreadAlive() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertFalse(builder.isPollingThreadAlive());
    }

    /**
     * Checks that a failed batch goes back in front of events queued after it.
     */
    @Test
    @DisplayName("failed batch is prepended ahead of newer events")
    public void failedBatchIsPrepended() {
        // First send fails, so "old" should be put back
        recordingClient.setStatusCodes(500, 200);
        BatchEventQueue queue = newQueue(10, 30);
        queue.enqueue(eventWithId("old"));
        assertFalse(queue.flushAllAndWait());

        // A newer event is queued behind it
        queue.enqueue(eventWithId("new"));

        // Order is old first, then new
        List<Map<String, Object>> remaining = new ArrayList<>(queue.getBatchQueue());
        assertEquals(2, remaining.size());
        assertEquals("old", eventId(remaining.get(0)));
        assertEquals("new", eventId(remaining.get(1)));
    }

    /**
     * Checks that a 413 batch is put back, and the next automatic flush still sends
     * at most eventsPerRequest events.
     *
     * @throws Exception If waiting for requests is interrupted.
     */
    @Test
    @DisplayName("413 is logged and prepended so the next auto flush sends at most eventsPerRequest")
    public void payloadTooLargeIsPrependedAndSplit() throws Exception {
        // First request gets 413, the next one succeeds
        recordingClient.setStatusCodes(413, 200);
        BatchEventQueue queue = newQueue(2, 30);
        queue.enqueue(eventWithId("a"));
        queue.enqueue(eventWithId("b"));

        // Wait for the 413 and for both events to be put back
        assertTrue(recordingClient.awaitPosts(1, 2, TimeUnit.SECONDS));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (queue.getBatchQueue().size() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(2, queue.getBatchQueue().size());

        // A third event triggers another size flush, which should only take two
        queue.enqueue(eventWithId("c"));
        assertTrue(recordingClient.awaitPosts(2, 2, TimeUnit.SECONDS));
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (queue.getBatchQueue().size() != 1 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }

        // Second request had two events and one is still waiting
        assertEquals(2, recordingClient.eventCountOf(1));
        assertEquals(1, queue.getBatchQueue().size());
    }

    /**
     * Checks that the flush callback runs exactly once per batch, with a null error on
     * success and a non-null error on failure.
     */
    @Test
    @DisplayName("flushCallback fires once with the real result")
    public void flushCallbackFiresOnce() {
        // Success case: callback runs once with no error
        AtomicInteger calls = new AtomicInteger();
        List<String> errors = new CopyOnWriteArrayList<>();
        BatchEventQueue successQueue = new BatchEventQueue(
                10, 30,
                (error, events) -> {
                    calls.incrementAndGet();
                    errors.add(error);
                },
                ACCOUNT_ID, SDK_KEY, loggerService, settingsManager);
        createdQueues.add(successQueue);
        successQueue.enqueue(new EventArchPayload());
        assertTrue(successQueue.flushAllAndWait());
        assertEquals(1, calls.get());
        assertNull(errors.get(0));

        // Failure case: callback runs once with an error message
        recordingClient.setStatusCodes(500);
        AtomicInteger failureCalls = new AtomicInteger();
        List<String> failureErrors = new CopyOnWriteArrayList<>();
        BatchEventQueue failureQueue = new BatchEventQueue(
                10, 30,
                (error, events) -> {
                    failureCalls.incrementAndGet();
                    failureErrors.add(error);
                },
                ACCOUNT_ID, SDK_KEY, loggerService, settingsManager);
        createdQueues.add(failureQueue);
        failureQueue.enqueue(new EventArchPayload());
        assertFalse(failureQueue.flushAllAndWait());
        assertEquals(1, failureCalls.get());
        assertNotNull(failureErrors.get(0));
    }

    /**
     * Checks that a batch size above the 5000 limit is treated as invalid and reset to 100.
     */
    @Test
    @DisplayName("eventsPerRequest over 5000 falls back to the default")
    public void eventsPerRequestOverLimitFallsBackToDefault() {
        WingifyInitOptions options = baseOptions();
        BatchEventData batchEventData = new BatchEventData();
        batchEventData.setEventsPerRequest(Constants.MAX_EVENTS_PER_REQUEST + 1);
        options.setBatchEventData(batchEventData);

        WingifyBuilder builder = builderWith(options);
        builder.initBatching();
        remember(builder);

        assertEquals(Constants.DEFAULT_EVENTS_PER_REQUEST, builder.options.getBatchEventData().getEventsPerRequest());
    }

    /**
     * Checks that shutdown tries the flush 3 times when every attempt fails,
     * closes the queue, and still releases it afterwards.
     */
    @Test
    @DisplayName("shutdown retries the flush 3 times, then gives up")
    public void shutdownRetriesThenGivesUp() {
        // Every flush attempt fails
        WingifyBuilder builder = builderWith(baseOptions());
        ScriptedFlushQueue queue = new ScriptedFlushQueue(false);
        createdQueues.add(queue);
        builder.setBatchEventQueue(queue);
        WingifyClient client = new WingifyClient(MINIMAL_SETTINGS, builder);

        client.shutdown();

        // One flush per attempt, and the queue is closed and released either way
        assertEquals(Constants.SHUTDOWN_FLUSH_MAX_ATTEMPTS, queue.flushCalls.get());
        assertTrue(queue.isClosed());
        assertNull(builder.getBatchEventQueue());
    }

    /**
     * Checks that shutdown stops retrying as soon as one attempt succeeds.
     */
    @Test
    @DisplayName("shutdown stops retrying after a successful attempt")
    public void shutdownStopsRetryingAfterSuccess() {
        // First flush fails, second succeeds
        WingifyBuilder builder = builderWith(baseOptions());
        ScriptedFlushQueue queue = new ScriptedFlushQueue(false, true);
        createdQueues.add(queue);
        builder.setBatchEventQueue(queue);
        WingifyClient client = new WingifyClient(MINIMAL_SETTINGS, builder);

        client.shutdown();

        // Exactly two attempts were made
        assertEquals(2, queue.flushCalls.get());
    }

    /**
     * Checks that the builder's queue is already detached while the final flush is
     * still running, so events tracked during shutdown are sent on their own.
     *
     * @throws Exception If the shutdown thread is interrupted.
     */
    @Test
    @DisplayName("shutdown detaches the queue before the final flush")
    public void shutdownDetachesQueueBeforeFlush() throws Exception {
        // Slow server so we can look at the builder mid-flush
        recordingClient.setDelayMs(300);
        WingifyBuilder builder = builderWith(baseOptions());
        builder.initBatching();
        remember(builder);
        BatchEventQueue queue = builder.getBatchEventQueue();
        queue.enqueue(new EventArchPayload());
        WingifyClient client = new WingifyClient(MINIMAL_SETTINGS, builder);

        // Run shutdown in the background and check while the send is in progress
        Thread shutdownThread = new Thread(client::shutdown);
        shutdownThread.start();
        Thread.sleep(100);
        assertNull(builder.getBatchEventQueue());
        assertTrue(queue.isClosed());

        shutdownThread.join(2000);
        assertEquals(1, recordingClient.posts.size());
    }

    /**
     * Checks that a closed queue ignores new events and does not start the flush timer.
     */
    @Test
    @DisplayName("closed queue ignores events and does not schedule a flush")
    public void closedQueueIgnoresEvents() {
        BatchEventQueue queue = newQueue(10, 30);
        queue.close();

        queue.enqueue(new EventArchPayload());

        assertTrue(queue.getBatchQueue().isEmpty());
        assertFalse(queue.isFlushScheduled());
    }

    /**
     * Checks that closing cancels a pending timer but keeps queued events for the final flush.
     */
    @Test
    @DisplayName("close cancels the timer and keeps queued events")
    public void closeCancelsTimerAndKeepsEvents() {
        BatchEventQueue queue = newQueue(10, 30);
        queue.enqueue(new EventArchPayload());
        assertTrue(queue.isFlushScheduled());

        queue.close();

        assertFalse(queue.isFlushScheduled());
        assertEquals(1, queue.getBatchQueue().size());
    }

    /**
     * Checks that a manual flush also sends events added while the first send is in progress.
     *
     * @throws Exception If the helper thread is interrupted.
     */
    @Test
    @DisplayName("flushAllAndWait sends events added during the send")
    public void manualFlushSendsLateArrivals() throws Exception {
        // Slow server so the second event arrives mid-send
        recordingClient.setDelayMs(200);
        BatchEventQueue queue = newQueue(10, 30);
        queue.enqueue(eventWithId("first"));

        // Add a second event while the first one is being sent
        Thread lateEnqueue = new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            queue.enqueue(eventWithId("late"));
        });
        lateEnqueue.start();

        assertTrue(queue.flushAllAndWait());
        lateEnqueue.join(1000);

        // Both events went out in two requests and the queue is empty
        assertEquals(2, recordingClient.posts.size());
        assertTrue(queue.getBatchQueue().isEmpty());
    }

    /**
     * Checks that the eb usage stat is set when default batching starts.
     */
    @Test
    @DisplayName("eb usage stat is set when the queue starts with defaults")
    public void ebSetWhenDefaultBatchingStarts() {
        UsageStatsUtil.getInstance().clearUsageStats();
        WingifyBuilder builder = builderWith(baseOptions());
        builder.initUsageStats();
        builder.initBatching();
        remember(builder);

        assertEquals(1, UsageStatsUtil.getInstance().getUsageStats().get("eb"));
    }

    /**
     * Checks that eb is not set when batching is disabled, even if batchEventData was passed.
     */
    @Test
    @DisplayName("eb usage stat is not set when batching is disabled")
    public void ebNotSetWhenBatchingDisabled() {
        UsageStatsUtil.getInstance().clearUsageStats();
        WingifyInitOptions options = baseOptions();
        options.setBatchEventData(new BatchEventData());
        options.setIsBatchingDisabled(true);
        WingifyBuilder builder = builderWith(options);
        builder.initUsageStats();
        builder.initBatching();
        remember(builder);

        assertFalse(UsageStatsUtil.getInstance().getUsageStats().containsKey("eb"));
    }

    /**
     * Checks that eb is not set when a gateway service handles batching.
     */
    @Test
    @DisplayName("eb usage stat is not set when a gateway is configured")
    public void ebNotSetWithGateway() {
        UsageStatsUtil.getInstance().clearUsageStats();
        WingifyInitOptions options = baseOptions();
        Map<String, Object> gatewayService = new HashMap<>();
        gatewayService.put("url", "https://gateway.example.com");
        options.setGatewayService(gatewayService);
        WingifyBuilder builder = builderWith(options);
        builder.initUsageStats();
        builder.initBatching();
        remember(builder);

        assertFalse(UsageStatsUtil.getInstance().getUsageStats().containsKey("eb"));
    }

    /**
     * Checks that eb is not added when usage stats are disabled.
     */
    @Test
    @DisplayName("eb usage stat is not set when usage stats are disabled")
    public void ebNotSetWhenUsageStatsDisabled() {
        UsageStatsUtil.getInstance().clearUsageStats();
        WingifyInitOptions options = baseOptions();
        options.setIsUsageStatsDisabled(true);
        WingifyBuilder builder = builderWith(options);
        builder.initUsageStats();
        builder.initBatching();
        remember(builder);

        assertTrue(UsageStatsUtil.getInstance().getUsageStats().isEmpty());
    }

    /**
     * Builds init options with the test account ID and SDK key.
     *
     * @return New init options.
     */
    private WingifyInitOptions baseOptions() {
        WingifyInitOptions options = new WingifyInitOptions();
        options.setSdkKey(SDK_KEY);
        options.setAccountId(ACCOUNT_ID);
        return options;
    }

    /**
     * Builds a WingifyBuilder with a logger and settings manager, without fetching settings.
     *
     * @param options The init options to use.
     * @return The prepared builder.
     */
    private WingifyBuilder builderWith(WingifyInitOptions options) {
        WingifyBuilder builder = new WingifyBuilder(options);
        builder.setLogger();
        builder.setSettingsManager();
        return builder;
    }

    /**
     * Creates a queue with no flush callback.
     *
     * @param eventsPerRequest    Batch size.
     * @param requestTimeInterval Seconds before a scheduled flush.
     * @return The new queue.
     */
    private BatchEventQueue newQueue(int eventsPerRequest, int requestTimeInterval) {
        BatchEventQueue queue = new BatchEventQueue(eventsPerRequest, requestTimeInterval, null, ACCOUNT_ID, SDK_KEY, loggerService, settingsManager);
        createdQueues.add(queue);
        return queue;
    }

    /**
     * Keeps the builder's queue so tearDown can stop its flush timer.
     *
     * @param builder The builder that just called initBatching.
     */
    private void remember(WingifyBuilder builder) {
        if (builder.getBatchEventQueue() != null) {
            createdQueues.add(builder.getBatchEventQueue());
        }
    }

    /**
     * Stops the shared network pool so leftover tasks from other tests cannot post
     * through the client this class attaches next.
     */
    private void shutdownNetworkPool() {
        ExecutorService executorService = NetworkManager.getInstance().getExecutorService();
        if (executorService == null) {
            return;
        }
        executorService.shutdownNow();
        try {
            executorService.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Creates an event tagged with a message ID so its position in the queue can be checked.
     *
     * @param id The message ID to set.
     * @return The tagged event.
     */
    private EventArchPayload eventWithId(String id) {
        EventArchPayload payload = new EventArchPayload();
        EventArchData data = new EventArchData();
        data.setMsgId(id);
        payload.setD(data);
        return payload;
    }

    /**
     * Reads the message ID back from a queued event map.
     *
     * @param event The queued event.
     * @return The message ID, or null if it is missing.
     */
    @SuppressWarnings("unchecked")
    private String eventId(Map<String, Object> event) {
        // Queued events are plain maps: { "d": { "msgId": ... } }
        Object d = event.get("d");
        if (d instanceof Map) {
            Object id = ((Map<String, Object>) d).get("msgId");
            if (id != null) {
                return id.toString();
            }
        }
        return null;
    }

    /**
     * Queue whose flushAllAndWait returns scripted results, so shutdown retries can be
     * tested without the network layer.
     */
    private class ScriptedFlushQueue extends BatchEventQueue {
        private final boolean[] results;
        private final AtomicInteger flushCalls = new AtomicInteger();

        /**
         * Creates the scripted queue.
         *
         * @param results Value returned by each flushAllAndWait call, in order. The last one repeats.
         */
        ScriptedFlushQueue(boolean... results) {
            super(10, 30, null, ACCOUNT_ID, SDK_KEY, loggerService, settingsManager);
            this.results = results;
        }

        /**
         * Counts the call and returns the next scripted result.
         *
         * @return The scripted result for this attempt.
         */
        @Override
        public boolean flushAllAndWait() {
            int index = Math.min(flushCalls.getAndIncrement(), results.length - 1);
            return results[index];
        }
    }

    /**
     * Test double that records POSTs and returns configured status codes in order.
     */
    private static class RecordingNetworkClient implements NetworkClientInterface {
        private final List<Integer> statusCodes = new CopyOnWriteArrayList<>();
        private final AtomicInteger nextStatus = new AtomicInteger(0);
        private final List<RequestModel> posts = new CopyOnWriteArrayList<>();
        private volatile int delayMs;

        /**
         * Creates the fake client.
         *
         * @param codes Status codes to return, in order. The last one repeats.
         */
        RecordingNetworkClient(int... codes) {
            setStatusCodes(codes);
        }

        /**
         * Replaces the status codes to return and starts again from the first one.
         *
         * @param codes Status codes to return, in order. The last one repeats.
         */
        void setStatusCodes(int... codes) {
            statusCodes.clear();
            for (int code : codes) {
                statusCodes.add(code);
            }
            nextStatus.set(0);
        }

        /**
         * Adds a delay before each POST returns, to simulate a slow server.
         *
         * @param delayMs Delay in milliseconds.
         */
        void setDelayMs(int delayMs) {
            this.delayMs = delayMs;
        }

        /**
         * Waits until at least count POSTs have been recorded.
         *
         * @param count   Number of POSTs to wait for.
         * @param timeout Maximum time to wait.
         * @param unit    Unit of the timeout.
         * @return true if the POSTs arrived in time, false on timeout.
         * @throws InterruptedException If the wait is interrupted.
         */
        boolean awaitPosts(int count, long timeout, TimeUnit unit) throws InterruptedException {
            // Poll the list in short sleeps until it is big enough or time runs out
            long deadline = System.nanoTime() + unit.toNanos(timeout);
            while (posts.size() < count) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return false;
                }
                Thread.sleep(Math.min(50L, Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remaining))));
            }
            return true;
        }

        /**
         * Counts the events in a recorded batch request.
         *
         * @param index Which recorded POST to inspect.
         * @return Number of events in its "ev" list, or 0 if the body is not a batch.
         */
        int eventCountOf(int index) {
            // Batch bodies look like { "ev": [ ...events ] }
            RequestModel request = posts.get(index);
            Object body = request.getBody();
            if (!(body instanceof Map)) {
                return 0;
            }
            Object events = ((Map<?, ?>) body).get("ev");
            if (events instanceof List) {
                return ((List<?>) events).size();
            }
            return 0;
        }

        /**
         * Returns an empty 200 response for any GET.
         *
         * @param request The GET request.
         * @return A 200 response with an empty JSON body.
         */
        @Override
        public ResponseModel GET(RequestModel request) {
            ResponseModel response = new ResponseModel();
            response.setStatusCode(200);
            response.setData("{}");
            return response;
        }

        /**
         * Records the POST and returns the next configured status code.
         *
         * @param request The POST request.
         * @return A response with the configured status, plus an error for non-2xx codes.
         */
        @Override
        public ResponseModel POST(RequestModel request) {
            // Other test classes start real batch queues. Their timers flush into this
            // shared client, so only record batches for this test's SDK key.
            String path = request.getPath();
            Map<String, String> query = request.getQuery();
            if (path == null || !path.contains("batch-events")
                    || query == null || !SDK_KEY.equals(query.get("env"))) {
                ResponseModel ignored = new ResponseModel();
                ignored.setStatusCode(200);
                ignored.setData("{}");
                return ignored;
            }

            // Simulate a slow server if a delay was set
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            posts.add(request);

            // Pick the next status code; once we run out, keep returning the last one
            int index = Math.min(nextStatus.getAndIncrement(), Math.max(0, statusCodes.size() - 1));
            int status = statusCodes.isEmpty() ? 200 : statusCodes.get(index);

            // Build the response, adding an error for non-2xx like the real client does
            ResponseModel response = new ResponseModel();
            response.setStatusCode(status);
            if (status < 200 || status >= 300) {
                response.setError(new Exception("Failed with status code: " + status));
            } else {
                response.setData("{}");
            }
            return response;
        }
    }
}
