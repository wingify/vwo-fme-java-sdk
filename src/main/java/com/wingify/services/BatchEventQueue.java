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
package com.wingify.services;

import com.wingify.WingifyClient;
import com.wingify.constants.Constants;
import com.wingify.models.FlushInterface;
import com.wingify.enums.ApiEnum;
import com.wingify.packages.logger.enums.LogLevelEnum;
import com.wingify.packages.network_layer.manager.NetworkManager;
import com.wingify.packages.network_layer.models.ResponseModel;
import com.wingify.utils.NetworkUtil;
import com.wingify.models.request.EventArchPayload;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutorService;

/**
 * Holds tracking events in memory and sends them to the batch events API.
 * Events are sent when eventsPerRequest is reached, when the scheduled flush fires,
 * or when flushEvents / shutdown asks for everything to be sent.
 */
public class BatchEventQueue {
    private final ConcurrentLinkedDeque<Map<String, Object>> batchQueue = new ConcurrentLinkedDeque<>();
    private final Object queueLock = new Object();
    private int eventsPerRequest = Constants.DEFAULT_EVENTS_PER_REQUEST;
    private int requestTimeInterval = Constants.DEFAULT_REQUEST_TIME_INTERVAL;
    private Timer flushTimer;
    private TimerTask scheduledFlush;
    private volatile boolean isClosed = false;
    private final int accountId;
    private final String sdkKey;
    private final FlushInterface flushCallback;
    private final LoggerService loggerService;
    private final SettingsManager settingsManager;

    /**
     * Creates a batch queue. No timer is started until the first event is added.
     *
     * @param eventsPerRequest    Maximum number of events sent in one automatic flush.
     * @param requestTimeInterval Seconds to wait before a scheduled flush.
     * @param flushCallback       Optional callback invoked once per batch with the result.
     * @param accountId           Account ID sent with each batch request.
     * @param sdkKey              SDK key sent with each batch request.
     * @param loggerService       Logger used for queue and send logs.
     * @param settingsManager     Settings manager that provides the collector host and prefix.
     */
    public BatchEventQueue(int eventsPerRequest, int requestTimeInterval, FlushInterface flushCallback, int accountId, String sdkKey, LoggerService loggerService, SettingsManager settingsManager) {
        this.eventsPerRequest = eventsPerRequest;
        this.requestTimeInterval = requestTimeInterval;
        this.flushCallback = flushCallback;
        this.accountId = accountId;
        this.sdkKey = sdkKey;
        this.loggerService = loggerService;
        this.settingsManager = settingsManager;
        loggerService.log(LogLevelEnum.DEBUG, "BatchEventQueue initialized with eventsPerRequest: " + eventsPerRequest + " and requestTimeInterval: " + requestTimeInterval);
    }

    /**
     * Adds an event to the end of the queue. Starts the flush timer if it is not running,
     * and sends a batch right away when the queue reaches eventsPerRequest.
     * Events are ignored once the queue has been closed by shutdown.
     *
     * @param eventData The event payload to queue.
     */
    public void enqueue(EventArchPayload eventData) {
        // Convert the event to a plain map and drop null fields before queueing it
        Map<String, Object> payload = WingifyClient.objectMapper.convertValue(eventData, Map.class);
        payload = NetworkUtil.removeNullValues(payload);

        // Check closed and add under the same lock so shutdown cannot slip in between
        synchronized (queueLock) {
            if (isClosed) {
                loggerService.log(LogLevelEnum.WARN, "Batch event queue is closed after shutdown. Event was not queued.");
                return;
            }
            batchQueue.addLast(payload);
        }
        loggerService.log(LogLevelEnum.DEBUG, "Event added to queue. Current queue size: " + batchQueue.size());

        // Make sure a flush is scheduled so this event does not wait forever
        scheduleFlushIfNeeded();

        // If the queue is full, send one batch now instead of waiting for the timer
        if (batchQueue.size() >= eventsPerRequest) {
            loggerService.log(LogLevelEnum.DEBUG, "Queue reached max capacity, flushing now...");
            flushNextBatchAsync();
        }
    }

    /**
     * Stops the flush timer and sends every queued event, waiting for the result.
     * Kept for compatibility with the Node SDK name; same as {@link #flushAllAndWait()}.
     *
     * @return true when the send succeeded or the queue was already empty, false otherwise.
     */
    public boolean flushAndClearInterval() {
        return flushAllAndWait();
    }

    /**
     * Stops the flush timer and sends every queued event on the calling thread.
     * Keeps going until the queue is empty, so events added while a send is in
     * progress are sent too. Stops at the first failed send.
     * Used by flushEvents and shutdown so they do not depend on the shared thread pool.
     *
     * @return true when every send succeeded or the queue was already empty, false otherwise.
     */
    public boolean flushAllAndWait() {
        // Cancel any pending scheduled flush; we are sending everything now
        cancelScheduledFlush();

        boolean hasSentAnything = false;
        while (true) {
            // Take every event currently in the queue
            List<Map<String, Object>> eventsToSend = takeEvents(Integer.MAX_VALUE);
            if (eventsToSend.isEmpty()) {
                if (!hasSentAnything) {
                    loggerService.log(LogLevelEnum.DEBUG, "Queue is empty, skipping flush.");
                }
                return true;
            }

            // Send on this thread so the caller knows the real result; a failed batch is already put back
            loggerService.log(LogLevelEnum.DEBUG, "Manual flush triggered. Flushing " + eventsToSend.size() + " events.");
            if (!sendBatch(eventsToSend)) {
                return false;
            }
            hasSentAnything = true;
        }
    }

    /**
     * Closes the queue for shutdown. New events are ignored and no flush timer is
     * started again. Events already in the queue stay there so they can still be flushed.
     */
    public void close() {
        synchronized (queueLock) {
            isClosed = true;
            cancelScheduledFlushLocked();
        }
    }

    /**
     * Returns whether the queue has been closed by shutdown.
     *
     * @return true after close has been called, false otherwise.
     */
    public boolean isClosed() {
        return isClosed;
    }

    /**
     * Sends up to eventsPerRequest events on the shared network thread pool without waiting.
     * Used by the flush timer and when the queue reaches its size limit.
     */
    public void flushNextBatchAsync() {
        // Take at most one batch worth of events from the front of the queue
        List<Map<String, Object>> eventsToSend = takeEvents(eventsPerRequest);
        if (eventsToSend.isEmpty()) {
            loggerService.log(LogLevelEnum.DEBUG, "Queue is empty, skipping flush.");
            return;
        }
        loggerService.log(LogLevelEnum.DEBUG, "Flushing " + eventsToSend.size() + " events.");

        // Without a thread pool (e.g. in some tests) send on this thread instead
        ExecutorService executorService = NetworkManager.getInstance().getExecutorService();
        if (executorService == null) {
            sendBatch(eventsToSend);
            return;
        }

        // Hand the send to the pool so the caller is not blocked by the HTTP call
        executorService.execute(() -> sendBatch(eventsToSend));
    }

    /**
     * Removes up to max events from the front of the queue.
     *
     * @param max Maximum number of events to take.
     * @return The events taken, in queue order. Empty when the queue is empty.
     */
    private List<Map<String, Object>> takeEvents(int max) {
        List<Map<String, Object>> eventsToSend = new ArrayList<>();
        synchronized (queueLock) {
            // Work out how many to take, then pull them off the front one by one
            int count = Math.min(max, batchQueue.size());
            for (int i = 0; i < count; i++) {
                Map<String, Object> event = batchQueue.pollFirst();
                if (event == null) {
                    break;
                }
                eventsToSend.add(event);
            }
        }
        return eventsToSend;
    }

    /**
     * Sends one batch to the server. On failure, including HTTP 413, the events are
     * put back at the front of the queue. The flush callback is called once with the result.
     *
     * @param eventsToSend The events to send in this request.
     * @return true when the server returned a 2xx status, false otherwise.
     */
    private boolean sendBatch(List<Map<String, Object>> eventsToSend) {
        int statusCode = -1;
        String errorMessage = null;
        boolean isSentSuccessfully = false;
        try {
            // Make the HTTP call and read the status code from the response
            ResponseModel response = NetworkUtil.sendPostBatchRequest(settingsManager, eventsToSend, accountId, sdkKey);
            if (response != null) {
                statusCode = response.getStatusCode();
                isSentSuccessfully = statusCode >= Constants.HTTP_OK && statusCode < Constants.HTTP_MULTIPLE_CHOICES;
                if (response.getError() != null) {
                    errorMessage = response.getError().getMessage();
                }
            }

            // 413 means the batch was too big; log it so the customer can lower eventsPerRequest
            if (statusCode == Constants.HTTP_PAYLOAD_TOO_LARGE) {
                loggerService.log(LogLevelEnum.ERROR, "CONFIG_BATCH_EVENT_LIMIT_EXCEEDED", new HashMap<String, Object>() {{
                    put("accountId", String.valueOf(accountId));
                    put("endPoint", "batch-events");
                    put("batchSize", String.valueOf(eventsToSend.size()));
                    put("an", ApiEnum.FLUSH_EVENTS.getValue());
                }});
            }
        } catch (Exception ex) {
            errorMessage = ex.getMessage();
            loggerService.log(LogLevelEnum.ERROR, "Error sending batch to Wingify server: " + ex.getMessage());
        }

        // Success: tell the callback and we are done
        if (isSentSuccessfully) {
            loggerService.log(LogLevelEnum.INFO, "Batch flush successful. Sent " + eventsToSend.size() + " events.");
            invokeFlushCallback(null, eventsToSend);
            return true;
        }

        // Failure: put the events back at the front so they are retried before newer ones
        prependFailedBatch(eventsToSend);
        loggerService.log(LogLevelEnum.ERROR, "BATCH_FLUSH_FAILED", new HashMap<String, Object>() {{
            put("an", ApiEnum.FLUSH_EVENTS.getValue());
            put("accountId", accountId);
        }});

        // Tell the callback about the failure, with a status-based message if we have nothing better
        if (errorMessage == null) {
            errorMessage = "Failed with status code: " + statusCode;
        }
        invokeFlushCallback(errorMessage, eventsToSend);
        return false;
    }

    /**
     * Puts a failed batch back at the front of the queue in its original order,
     * then makes sure a flush is scheduled to retry it.
     *
     * @param eventsToSend The events that failed to send.
     */
    private void prependFailedBatch(List<Map<String, Object>> eventsToSend) {
        synchronized (queueLock) {
            // Add from last to first so the original order is kept at the front
            for (int i = eventsToSend.size() - 1; i >= 0; i--) {
                batchQueue.addFirst(eventsToSend.get(i));
            }
        }
        scheduleFlushIfNeeded();
    }

    /**
     * Calls the customer's flush callback, if one was provided.
     *
     * @param error  Error message for a failed send, or null on success.
     * @param events The events that were in the batch.
     */
    private void invokeFlushCallback(String error, List<Map<String, Object>> events) {
        if (flushCallback == null) {
            return;
        }
        flushCallback.onFlush(error, events.toString());
    }

    /**
     * Schedules a flush after requestTimeInterval seconds if none is pending.
     * Does nothing once the queue is closed.
     */
    private void scheduleFlushIfNeeded() {
        synchronized (queueLock) {
            if (!isClosed && scheduledFlush == null) {
                scheduleFlushLocked();
            }
        }
    }

    /**
     * Schedules a one-shot flush. After it runs, it schedules another one only if
     * events are still waiting; otherwise the timer is cancelled.
     * The caller must hold queueLock.
     */
    private void scheduleFlushLocked() {
        // Create the timer lazily as a daemon thread so it never keeps the JVM alive
        if (flushTimer == null) {
            flushTimer = new Timer("wingify-batch-event-timer", true);
        }
        scheduledFlush = new TimerTask() {
            /**
             * Sends the next batch, then decides whether another flush is needed.
             */
            @Override
            public void run() {
                flushNextBatchAsync();

                // Re-arm only if events are still queued and shutdown has not closed the queue
                synchronized (queueLock) {
                    scheduledFlush = null;
                    if (!isClosed && !batchQueue.isEmpty()) {
                        scheduleFlushLocked();
                    } else {
                        cancelScheduledFlushLocked();
                    }
                }
            }
        };

        // Fire once after the configured interval
        flushTimer.schedule(scheduledFlush, requestTimeInterval * 1000L);
        loggerService.log(LogLevelEnum.DEBUG, "Batch timer initialized with interval: " + requestTimeInterval + " seconds.");
    }

    /**
     * Cancels any pending scheduled flush and stops the timer thread.
     */
    private void cancelScheduledFlush() {
        synchronized (queueLock) {
            cancelScheduledFlushLocked();
        }
    }

    /**
     * Cancels any pending scheduled flush and stops the timer thread.
     * The caller must hold queueLock.
     */
    private void cancelScheduledFlushLocked() {
        // Cancel the pending flush task, if any
        if (scheduledFlush != null) {
            scheduledFlush.cancel();
            scheduledFlush = null;
        }

        // Stop the timer thread; a new one is created on the next enqueue
        if (flushTimer != null) {
            flushTimer.cancel();
            flushTimer.purge();
            flushTimer = null;
        }
    }

    /**
     * Returns the live queue of pending events.
     *
     * @return The queue of events waiting to be sent.
     */
    public Queue<Map<String, Object>> getBatchQueue() {
        return batchQueue;
    }

    /**
     * Returns whether a flush is currently scheduled.
     *
     * @return true when a scheduled flush is pending, false otherwise.
     */
    public boolean isFlushScheduled() {
        synchronized (queueLock) {
            return scheduledFlush != null;
        }
    }
}
