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
package com.wingify;

import com.fasterxml.jackson.databind.JsonNode;
import com.wingify.constants.Constants;
import com.wingify.enums.ApiEnum;
import com.wingify.models.BatchEventData;
import com.wingify.models.FlushInterface;
import com.wingify.models.Settings;
import com.wingify.models.user.WingifyInitOptions;
import com.wingify.packages.logger.enums.LogLevelEnum;
import com.wingify.packages.network_layer.manager.NetworkManager;

import com.wingify.packages.storage.Storage;
import com.wingify.services.BatchEventQueue;
import com.wingify.services.LoggerService;
import com.wingify.services.SettingsManager;
import com.wingify.utils.DataTypeUtil;
import com.wingify.utils.UsageStatsUtil;

import java.util.HashMap;
import java.util.Map;

import static com.wingify.utils.LogMessageUtil.*;


public class WingifyBuilder {
    private WingifyClient wingifyClient;
    public WingifyInitOptions options;
    private SettingsManager settingFileManager;
    private String settings;
    private String originalSettings;
    private boolean isSettingsFetchInProgress;
    private boolean isValidPollIntervalPassedFromInit = false;
    private LoggerService loggerService;
    private BatchEventQueue batchEventQueue;
    private volatile boolean isPollingStopped = false;
    private Thread pollingThread;

    public WingifyBuilder(WingifyInitOptions options) {
        this.options = options;
    }

    // Set WingifyClient instance
    public void setWingifyClient(WingifyClient wingifyClient) {
        this.wingifyClient = wingifyClient;

        // if poll_interval is not present in options, set it to the pollInterval from settings
        updatePollIntervalAndCheckAndPoll(settings, true);
    }

    /**
     * Sets the network manager with the provided client and development mode options.
     * @return The WingifyBuilder instance.
     */
    public WingifyBuilder setNetworkManager() {
        NetworkManager networkInstance = NetworkManager.getInstance();
        
        // Set logger service first so it can be used for logging during configuration
        networkInstance.setLoggerService(loggerService);
        
        // Configure thread pool (always call, uses defaults if no config provided)
        networkInstance.configureThreadPool(this.options != null ? this.options.getThreadPoolConfig() : null);
        
        // Attach network client
        if (this.options != null && this.options.getNetworkClientInterface() != null) {
            networkInstance.attachClient(this.options.getNetworkClientInterface());
        } else {
            networkInstance.attachClient();
        }
        
        // Set retry configuration
        networkInstance.setRetryConfig(this.options != null ? this.options.getRetryConfig() : null);
        networkInstance.getConfig().setDevelopmentMode(false);
        loggerService.log(LogLevelEnum.DEBUG, "SERVICE_INITIALIZED", new HashMap<String, Object>() {
            {
                put("brand", getBrand(options.getIsViaVWO()));
                put("service", "Network Layer");
                put("an", ApiEnum.INIT.getValue());
            }
        });
        return this;
    }

    /**
     * Fetches settings asynchronously, ensuring no parallel fetches.
     * @param forceFetch - Force fetch ignoring cache.
     * @return The fetched settings.
     */
    public String fetchSettings(Boolean forceFetch) {
        // Check if a fetch operation is already in progress
        if (isSettingsFetchInProgress || settingFileManager == null) {
            // Avoid parallel fetches
            return null; // Or throw an exception, or handle as needed
        }

        // Set the flag to indicate that a fetch operation is in progress
        isSettingsFetchInProgress = true;

        try {
            // Retrieve the settings synchronously
            String settings = settingFileManager.getSettings(forceFetch);

            if (!forceFetch) {
                // Store the original settings
                originalSettings = settings;
            }

            // Clear the flag to indicate that the fetch operation is complete
            isSettingsFetchInProgress = false;

            // Return the fetched settings
            return settings;
        } catch (Exception e) {
            loggerService.log(LogLevelEnum.ERROR, "ERROR_FETCHING_SETTINGS", new HashMap<String, Object>() {
                {
                    put("err", e.toString());
                    put("accountId", options.getAccountId().toString());
                    put("sdkKey", options.getSdkKey());
                }
            });
            // Clear the flag to indicate that the fetch operation is complete
            isSettingsFetchInProgress = false;

            // Return null or handle the error as needed
            return null;
        }
    }

    /**
     * Gets the settings, fetching them if not cached or if forced.
     * @param forceFetch - Force fetch ignoring cache.
     * @return The fetched settings.
     */
    public String getSettings(Boolean forceFetch) {
        this.settings = fetchSettings(forceFetch);
        return this.settings;
    }

    /**
     * Sets the storage connector for the Wingify instance.
     * @return  The instance of this builder.
     */
    public WingifyBuilder setStorage(){
        if (options != null && options.getStorage() != null) {
            Storage.getInstance().attachConnector(options.getStorage());
        }
        return this;
    }

    /**
     * Sets the settings manager for the Wingify instance.
     * @return The instance of this builder.
     */
    public WingifyBuilder setSettingsManager() {
        if (options == null){
            return this;
        }
        settingFileManager = new SettingsManager(options, loggerService);
        // Set the SettingsManager reference in LogManager to avoid circular dependency
        if (loggerService != null) {
            loggerService.setSettingsManager(settingFileManager);
        }
        return this;
    }

    /**
     * Sets the logger for the Wingify instance.
     * @return The instance of this builder.
     */
    
    public WingifyBuilder setLogger() {
        try {
            loggerService = new LoggerService(createLoggerConfig());
            loggerService.log(LogLevelEnum.DEBUG, "SERVICE_INITIALIZED", new HashMap<String, Object>() {
                {
                    put("brand", getBrand(options.getIsViaVWO()));
                    put("service", "Logger");
                }
            });
        } catch (Exception e) {
            String message = buildMessage("Error occurred while initializing Logger : " + e.getMessage(), null);
            System.err.println(message);
        }
        return this;
    }

    private Map<String, Object> createLoggerConfig() {
        Map<String, Object> config = (this.options != null && this.options.getLogger() != null)
                ? new HashMap<>(this.options.getLogger())
                : new HashMap<>();
        if (this.options != null) {
            config.putIfAbsent("isViaVWO", this.options.getIsViaVWO());
        }
        return config;
    }

    /**
     * This method is used to get the logger service
     * @return LoggerService
     */
    public LoggerService getLoggerService() {
        return this.loggerService;
    }

    /**
     * This method is used to get the settings manager
     * @return SettingsManager
     */
    public SettingsManager getSettingsManager() {
        return this.settingFileManager;
    }

    /**
     * This method is used to get the batch event queue
     * @return BatchEventQueue
     */
    public BatchEventQueue getBatchEventQueue() {
        return this.batchEventQueue;
    }

    /**
     * Sets the batch event queue. Shutdown passes null to detach the queue after
     * the remaining events have been flushed.
     *
     * @param batchEventQueue The queue to store, or null to detach it.
     */
    public void setBatchEventQueue(BatchEventQueue batchEventQueue) {
        this.batchEventQueue = batchEventQueue;
    }

    /**
     * Stops the settings polling loop so shutdown can complete.
     * Safe to call when polling was never started.
     */
    public void stopPolling() {
        // Tell the loop to exit on its next check
        this.isPollingStopped = true;

        // Wake the thread if it is sleeping between polls so it exits right away
        if (this.pollingThread != null) {
            this.pollingThread.interrupt();
        }
    }

    /**
     * Initializes the polling with the provided poll interval.
     * @return The instance of this builder.
     */
    public WingifyBuilder initPolling() {
        if (this.options.getPollInterval() != null && DataTypeUtil.isInteger(this.options.getPollInterval()) && this.options.getPollInterval() >= 1000) {
            // this is to check if the poll_interval passed in options is valid
            isValidPollIntervalPassedFromInit = true;
            try {
                startPollingThread();
            } catch (Exception e) {
                loggerService.log(LogLevelEnum.ERROR, "Error occurred while initializing polling, Error: " + e.getMessage());
            }
            return this;
        } else if (this.options.getPollInterval() != null) {
            // only log error if poll_interval is present in options
            loggerService.log(LogLevelEnum.ERROR, "INVALID_POLLING_CONFIGURATION", new HashMap<String, Object>() {
                {
                    put("key", "pollInterval");
                    put("correctType", "number");
                    put("an", ApiEnum.INIT.getValue());
                }
            });
            return this;
        }
        return this;
    }

    public void updatePollIntervalAndCheckAndPoll(String settings, boolean shouldCheckAndPoll) {
        // only update the poll_interval if poll_interval is not valid or not present in options
        Settings processedSettings = null;
        if (settings != null && !settings.isEmpty()) {
            try {
                processedSettings = WingifyClient.objectMapper.readValue(settings, Settings.class);
            } catch (Exception ignored) {}
        }
        if (!isValidPollIntervalPassedFromInit && processedSettings != null) {
            this.options.setPollInterval(processedSettings.getPollInterval());
            if (processedSettings.getPollInterval() == Constants.DEFAULT_POLL_INTERVAL) {
                loggerService.log(LogLevelEnum.DEBUG, "USING_POLL_INTERVAL_FROM_SETTINGS", new HashMap<String, Object>() {
                    {
                        put("source", "default");
                        put("pollInterval", String.valueOf(Constants.DEFAULT_POLL_INTERVAL));
                    }
                });
            } else {
                loggerService.log(LogLevelEnum.DEBUG, "USING_POLL_INTERVAL_FROM_SETTINGS", new HashMap<String, Object>() {
                    {
                        put("source", "settings");
                        put("pollInterval", options.getPollInterval().toString());
                    }
                });
            }
        }

        if (shouldCheckAndPoll && !isValidPollIntervalPassedFromInit && processedSettings != null) {
            startPollingThread();
        }
    }

    /**
     * Starts the settings polling loop on a named daemon thread and keeps a
     * reference to it so stopPolling can interrupt it.
     */
    private void startPollingThread() {
        // Daemon thread so polling never keeps the JVM alive on exit
        this.pollingThread = new Thread(this::checkAndPoll, "wingify-settings-poll");
        this.pollingThread.setDaemon(true);
        this.pollingThread.start();
    }

    /**
     * Initializes the usage stats for the Wingify instance.
     * @return The instance of this builder.
     */
    public WingifyBuilder initUsageStats() {

        // if usageStatsDisabled is not null and is true, then return
        if (this.options.getIsUsageStatsDisabled() != null && this.options.getIsUsageStatsDisabled()) {
            return this;
        }
       
        UsageStatsUtil.getInstance().setUsageStats(this.options);
        

        return this;
    }

    /**
     * Checks and polls for settings updates at the provided interval.
     */
    private void checkAndPoll() {
        String latestSettings = null;
        // Keep polling until shutdown calls stopPolling
        while (!isPollingStopped) {
            try {
                // Sleep for the polling interval
                Thread.sleep(this.options.getPollInterval());
                latestSettings = getSettings(true);
                if (originalSettings != null && latestSettings != null) {
                    JsonNode latestSettingJsonNode = WingifyClient.objectMapper.readTree(latestSettings);
                    JsonNode originalSettingsJsonNode = WingifyClient.objectMapper.readTree(originalSettings);
                    if (!latestSettingJsonNode.equals(originalSettingsJsonNode)) {
                        updateSettingsOnBuilder(latestSettings);
                    } else {
                        loggerService.log(LogLevelEnum.INFO, "POLLING_NO_CHANGE_IN_SETTINGS", new HashMap<String, Object>() {
                            {
                                put("brand", getBrand(options.getIsViaVWO()));
                            }
                        });
                    }
                } else if ((originalSettings == null && latestSettings != null) || (originalSettings != null && latestSettings == null)) {
                    updateSettingsOnBuilder(latestSettings);
                }
            } catch (InterruptedException e) {
                // stopPolling interrupts the sleep on purpose, so exit quietly instead of logging an error
                if (isPollingStopped) {
                    Thread.currentThread().interrupt();
                    break;
                }
                final String finalLatestSettings = latestSettings;
                loggerService.log(LogLevelEnum.ERROR, "ERROR_UPDATING_SETTINGS", new HashMap<String, Object>() {
                    {
                        put("err", e.getMessage());
                        put("an", Constants.POLLING);
                        put("originalSettings", originalSettings);
                        put("latestSettings", finalLatestSettings);
                    }
                });
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                final String finalLatestSettings = latestSettings;
                loggerService.log(LogLevelEnum.ERROR, "ERROR_UPDATING_SETTINGS", new HashMap<String, Object>() {
                    {
                        put("err", e.getMessage());
                        put("an", Constants.POLLING);
                        put("originalSettings", originalSettings);
                        put("latestSettings", finalLatestSettings);
                    }
                });
            }
        }
    }

    /**
     * This method is used to update the settings on the WingifyBuilder instance
     * @param latestSettings The latest settings to be updated
     */
    private void updateSettingsOnBuilder(String latestSettings) {
        try {
            if (wingifyClient != null) {
                String updatedSettings = wingifyClient.updateSettings(latestSettings);
                if (updatedSettings != null) {
                    loggerService.log(LogLevelEnum.INFO, "POLLING_SET_SETTINGS", new HashMap<String, Object>() {
                        {
                            put("brand", getBrand(options.getIsViaVWO()));
                        }
                    });
                    originalSettings = latestSettings;
                    updatePollIntervalAndCheckAndPoll(originalSettings, false);
                }
            }
        } catch (Exception e) {
            loggerService.log(LogLevelEnum.ERROR, "ERROR_UPDATING_SETTINGS", new HashMap<String, Object>() {
                {
                    put("err", e.getMessage());
                    put("originalSettings", originalSettings);
                    put("latestSettings", latestSettings);
                    put("an", Constants.POLLING);
                }
            });
        } 
    }

    /**
     * Gets the original settings string
     * @return The original settings string
     */
    public String getOriginalSettings() {
        return this.originalSettings;
    }

    /**
     * Gets the settings service instance
     * @return The settings service instance
     */
    public SettingsManager getSettingsService() {
        return this.settingFileManager;
    }

    /**
     * Creates the batch event queue. Batching is on by default with 100 events or
     * 3 seconds. It is skipped when a gateway service is configured or when
     * isBatchingDisabled is true. User batchEventData values override the defaults,
     * and invalid values fall back to the defaults.
     *
     * @return The instance of this builder.
     */
    public WingifyBuilder initBatching() {
        // The gateway does its own batching, so the SDK must not batch on top of it
        if (settingFileManager != null && settingFileManager.isGatewayServiceProvided) {
            loggerService.log(LogLevelEnum.WARN, "Gateway service is configured. Event batching will be handled by the gateway. SDK batching is disabled.");
            return this;
        }

        // Customer opted out, so every event is sent on its own
        if (Boolean.TRUE.equals(this.options.getIsBatchingDisabled())) {
            loggerService.log(LogLevelEnum.DEBUG, "Event Batching functionality not initialized. SDK batching is disabled.");
            return this;
        }

        // Start from the defaults, then take whatever the customer passed in
        BatchEventData userBatchEventData = this.options.getBatchEventData();
        int eventsPerRequest = Constants.DEFAULT_EVENTS_PER_REQUEST;
        int requestTimeInterval = Constants.DEFAULT_REQUEST_TIME_INTERVAL;
        FlushInterface flushCallback = null;
        if (userBatchEventData != null) {
            eventsPerRequest = userBatchEventData.getEventsPerRequest();
            requestTimeInterval = userBatchEventData.getRequestTimeInterval();
            flushCallback = userBatchEventData.getFlushCallback();
        }

        // Batch size must be between 1 and the server limit; anything else falls back to the default
        if (eventsPerRequest <= 0 || eventsPerRequest > Constants.MAX_EVENTS_PER_REQUEST) {
            loggerService.log(LogLevelEnum.ERROR, "INVALID_EVENTS_PER_REQUEST_VALUE", new HashMap<String, Object>() {{
                put("an", ApiEnum.INIT.getValue());
            }});
            eventsPerRequest = Constants.DEFAULT_EVENTS_PER_REQUEST;
        }

        // A zero or negative interval would never fire, so fall back to the default
        if (requestTimeInterval <= 0) {
            loggerService.log(LogLevelEnum.ERROR, "INVALID_REQUEST_TIME_INTERVAL_VALUE", new HashMap<String, Object>() {{
                put("an", ApiEnum.INIT.getValue());
            }});
            requestTimeInterval = Constants.DEFAULT_REQUEST_TIME_INTERVAL;
        }

        // Store the final values back on options so usage stats report what is really used
        BatchEventData mergedBatchEventData = new BatchEventData();
        mergedBatchEventData.setEventsPerRequest(eventsPerRequest);
        mergedBatchEventData.setRequestTimeInterval(requestTimeInterval);
        mergedBatchEventData.setFlushCallback(flushCallback);
        this.options.setBatchEventData(mergedBatchEventData);

        // Create the queue; its timer only starts when the first event arrives
        this.batchEventQueue = new BatchEventQueue(
                eventsPerRequest,
                requestTimeInterval,
                flushCallback,
                this.options.getAccountId(),
                this.options.getSdkKey(),
                loggerService,
                settingFileManager
        );

        // Report batching in usage stats only now that the queue is really running
        if (!Boolean.TRUE.equals(this.options.getIsUsageStatsDisabled())) {
            UsageStatsUtil.getInstance().markEventBatchingUsed();
        }
        loggerService.log(LogLevelEnum.DEBUG, "Event Batching initialized successfully in SDK.");
        return this;
    }

    /**
     * Returns whether the settings polling thread is still running.
     *
     * @return true when the poll loop has been started and has not yet stopped, false otherwise.
     */
    public boolean isPollingThreadAlive() {
        return this.pollingThread != null && this.pollingThread.isAlive();
    }

}
