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

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wingify.api.GetFlagAPI;
import com.wingify.api.SetAttributeAPI;
import com.wingify.api.TrackEventAPI;
import com.wingify.models.schemas.SettingsSchema;
import com.wingify.models.user.WingifyUserContext;
import com.wingify.models.user.GetFlag;
import com.wingify.models.Settings;
import com.wingify.models.user.WingifyInitOptions;
import com.wingify.packages.logger.enums.LogLevelEnum;
import com.wingify.utils.AliasingUtil;
import com.wingify.services.BatchEventQueue;
import com.wingify.services.InternalEventsSamplingService;
import com.wingify.utils.DataTypeUtil;
import com.wingify.utils.LogMessageUtil;
import com.wingify.utils.SettingsUtil;
import com.wingify.utils.EventUtil;
import com.wingify.constants.Constants;
import com.wingify.enums.EventEnum;
import com.wingify.enums.ApiEnum;
import com.wingify.utils.UserIdUtil;
import com.wingify.utils.FunctionUtil;
import com.wingify.utils.UUIDUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public class WingifyClient {
    private Settings processedSettings;
    public String settings;
    private WingifyInitOptions options;
    private Boolean isSettingsValid = false;
    public static ObjectMapper objectMapper = new ObjectMapper(){
        {
            configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        }
    };
    private WingifyBuilder wingifyBuilder;
    private boolean isShutdown = false;

    public WingifyClient(String settings, WingifyBuilder wingifyBuilder) {
        try {
            this.options = wingifyBuilder.options;
            this.wingifyBuilder = wingifyBuilder;
            if (settings == null) {
                return;
            }
            this.settings = settings;
            this.processedSettings = objectMapper.readValue(settings, Settings.class);
            if (!DataTypeUtil.isNull(this.processedSettings.getCollectionPrefix()) && !this.processedSettings.getCollectionPrefix().isEmpty()) {
                this.wingifyBuilder.getSettingsManager().collectionPrefix = this.processedSettings.getCollectionPrefix();
            }
            // Keep parsed settings in sync for sampling lookups (e.g. debug events)
            this.wingifyBuilder.getSettingsManager().setProcessedSettings(this.processedSettings);
            SettingsUtil.processSettings(this.processedSettings, this.wingifyBuilder.getLoggerService());
        } catch (Exception exception) {
           System.err.println("exception occurred while parsing settings " + exception.getMessage());
        }
    }

    /**
     * This method is used to send the sdk init event
     * @param settingsInitTime The time taken to initialize the settings
     */
    protected void sendSdkInitAndUsageStatsEvent(long settingsInitTime) {
        try {
            if ( this.processedSettings == null ) {
                throw new IllegalStateException("processedSettings is null");
            }
            // get sdk meta info from settings
            Map<String, Object> sdkMetaInfo = this.processedSettings.getSdkMetaInfo();
            // if sdk meta info is not present, then return
            // if wasInitializedEarlier in sdk meta info is false or is absent, then send the sdk init event
            if (sdkMetaInfo == null || (sdkMetaInfo.get("wasInitializedEarlier") == null || !sdkMetaInfo.get("wasInitializedEarlier").equals(true))) {
                // check if settings are valid on init
                if (this.wingifyBuilder.getSettingsService().isSettingsValidOnInit) {
                    // send the sdk init event
                    EventUtil.sendSdkInitEvent(this.wingifyBuilder.getSettingsManager(), EventEnum.WINGIFY_SDK_INIT_EVENT.getValue());
                }
            }

            // get internal events sampling service
            InternalEventsSamplingService internalEventsSamplingService =
                this.wingifyBuilder.getSettingsManager().getInternalEventsSamplingService();
            // get usage stats account id from settings 
            Integer usageStatsAccountId = this.processedSettings.getUsageStatsAccountId();
            // check if valid usage stats account id and should send usage stats event is true
            if (!DataTypeUtil.isNull(usageStatsAccountId) && usageStatsAccountId != 0
                && internalEventsSamplingService.shouldSendUsageStatsEvent(this.processedSettings)) {
                EventUtil.sendUsageStatsEvent(
                    this.wingifyBuilder.getSettingsManager(),
                    usageStatsAccountId,
                    this.wingifyBuilder.getSettingsManager().settingsFetchTime,
                    settingsInitTime,
                    this.options
                );
            }
        } catch (Exception exception) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "SDK_INIT_EVENT_FAILED", new HashMap<String, Object>() {{
                put("err", exception.getMessage());
                put("an", ApiEnum.INIT.getValue());
            }});
        }
    }

    /**
     * This method is used to get the flag value for the given feature key
     * @param featureKey Feature key for which the flag value is to be fetched
     * @param context User context
     * @return GetFlag object containing the flag values
     */
    public GetFlag getFlag(String featureKey, WingifyUserContext context) {
        String apiName = "getFlag";
        String uuid = null;
        try {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.DEBUG, "API_CALLED", new HashMap<String, Object>() {{
                put("apiName", apiName);
            }});

            if (context == null || context.getId() == null || context.getId().isEmpty()) {
                throw new IllegalArgumentException("User ID is required");
            }

            if (!DataTypeUtil.isNull(context.getBucketingSeed())) {
                if (!DataTypeUtil.isString(context.getBucketingSeed())
                        || context.getBucketingSeed().trim().isEmpty()) {
                    wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "INVALID_BUCKETING_SEED", new HashMap<String, Object>() {{
                    }});
                    context.setBucketingSeed(null);
                }
            }
            // get UUID from context
            uuid = this.getUUIDFromContext(context, apiName);

            if (featureKey == null || featureKey.isEmpty()) {
                throw new IllegalArgumentException("Feature Key is required");
            }

            if (!this.validateSettings(this.processedSettings, ApiEnum.GET_FLAG)) {
                return new GetFlag(false, new ArrayList<>(), context.getSessionId(), uuid);
            }

            // create Service Container instance
            ServiceContainer serviceContainer = new ServiceContainer(context.getId(), this.wingifyBuilder.getLoggerService(), this.wingifyBuilder.getSettingsManager(), this.options, wingifyBuilder.getBatchEventQueue(), this.processedSettings);

            // get userId from gateway service
            if (this.options.getIsAliasingEnabled()) {
                context.setId(UserIdUtil.getUserId(context.getId(), serviceContainer));
                serviceContainer.setUuid(context.getId(), true);
                // regenerate uuid with the resolved userId (handles case where aliasing changed the userId)
                uuid = this.getUUIDFromContext(context, apiName);
            }
            serviceContainer.setUuid(uuid, false);

            return GetFlagAPI.getFlag(featureKey, context, serviceContainer);
        } catch (Exception exception) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "EXECUTION_FAILED", new HashMap<String, Object>() {{
                put("apiName", "getFlag");
                put("err", exception.getMessage());
                put("an", ApiEnum.GET_FLAG.getValue());
            }});
            if (context != null) {
                return new GetFlag(false, new ArrayList<>(), context.getSessionId(), uuid);
            }
            return new GetFlag(false, new ArrayList<>(), FunctionUtil.generateSessionId(), null);
        }
    }

    /**
     * This method is used to track the event
     * @param eventName Event name to be tracked
     * @param context User context
     * @param eventProperties event properties to be sent for the event
     * @return Map containing the event name and its status
     */
    private Map<String, Boolean> track(String eventName, WingifyUserContext context, Map<String, ?> eventProperties) {
        String apiName = "trackEvent";
        Map<String, Boolean> resultMap = new HashMap<>();
        String uuid = null;
        try {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.DEBUG, "API_CALLED", new HashMap<String, Object>() {{
                put("apiName", apiName);
            }});
            
            if (!DataTypeUtil.isString(eventName)) {
                wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "INVALID_PARAM", new HashMap<String, Object>() {{
                    put("apiName", apiName);
                    put("key", "eventName");
                    put("type", DataTypeUtil.getType(eventName));
                    put("correctType", "String");
                }});
                throw new IllegalArgumentException("TypeError: Event-name should be a string");
            }

            if (context == null || context.getId() == null || context.getId().isEmpty()) {
                throw new IllegalArgumentException("User ID is required");
            }
            // get UUID from context
            uuid = this.getUUIDFromContext(context, apiName);

            if (!this.validateSettings(this.processedSettings, ApiEnum.TRACK_EVENT)) {
                resultMap.put(eventName, false);
                return resultMap;
            }

            // create Service Container instance
            ServiceContainer serviceContainer = new ServiceContainer(context.getId(), this.wingifyBuilder.getLoggerService(), this.wingifyBuilder.getSettingsManager(), this.options, wingifyBuilder.getBatchEventQueue(), this.processedSettings);

            // get userId from gateway service
            if (this.options.getIsAliasingEnabled()) {
                context.setId(UserIdUtil.getUserId(context.getId(), serviceContainer));
                serviceContainer.setUuid(context.getId(), true);
            }
            serviceContainer.setUuid(uuid, false);

            Boolean result = TrackEventAPI.track(eventName, context, eventProperties, serviceContainer);
            if (result) {
                resultMap.put(eventName, true);
            } else {
                resultMap.put(eventName, false);
            }
            return resultMap;
        } catch (Exception exception) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "EXECUTION_FAILED", new HashMap<String, Object>() {{
                put("apiName", apiName);
                put("err", exception.getMessage());
                put("an", ApiEnum.TRACK_EVENT.getValue());
            }});
            resultMap.put(eventName, false);
            return resultMap;
        }
    }

    /**
     * Overloaded function if event properties need to be passed
     * calls track method to track the event
     * @param eventName Event name to be tracked
     * @param context User context
     * @param eventProperties event properties to be sent for the event
     * @return Map containing the event name and its status
     */
    public Map<String, Boolean> trackEvent(String eventName, WingifyUserContext context, Map<String, ?> eventProperties) {
        return track(eventName, context, eventProperties);
    }

    /**
     * Overloaded function for no event properties
     * calls track method to track the event
     * @param eventName Event name to be tracked
     * @param context User context
     * @return Map containing the event name and its status
     */
    public Map<String, Boolean> trackEvent(String eventName, WingifyUserContext context) {
        return track(eventName, context, new HashMap<>());
    }


    /**
     * Sets an attribute for a user in the context provided.
     * This method validates the types of the inputs before proceeding with the API call.
     * @param attributeMap - Map of attribute key and value to be set
     * @param context User context
     */
    public void setAttribute(Map<String, Object> attributeMap, WingifyUserContext context) {
        String apiName = "setAttribute";
        String uuid = null;
        try {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.DEBUG, "API_CALLED", new HashMap<String, Object>() {{
                put("apiName", apiName);
            }});
            // get UUID from context
            uuid = this.getUUIDFromContext(context, apiName);
            if (attributeMap == null || attributeMap.isEmpty()) {
                throw new IllegalArgumentException("TypeError: attributeMap should be a non-empty map of type Map<String, Object>");
            }

            // Validate attribute values
            for (Map.Entry<String, Object> entry : attributeMap.entrySet()) {
                Object value = entry.getValue();
                if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                    wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "INVALID_PARAM", new HashMap<String, Object>() {{
                        put("apiName", apiName);
                        put("key", "attributeValue");
                        put("type", value != null ? value.getClass().getSimpleName() : "null");
                        put("correctType", "String, Number, or Boolean");
                    }}, false);
                    throw new IllegalArgumentException("TypeError: Attribute value must be a String, Number, or Boolean");
                }
            }

            if (context == null || context.getId() == null || context.getId().isEmpty()) {
                throw new IllegalArgumentException("User ID is required");
            }

            if (!this.validateSettings(this.processedSettings, ApiEnum.SET_ATTRIBUTE)) {
                return;
            }

            // create Service Container instance
            ServiceContainer serviceContainer = new ServiceContainer(context.getId(), this.wingifyBuilder.getLoggerService(), this.wingifyBuilder.getSettingsManager(), this.options, wingifyBuilder.getBatchEventQueue(), this.processedSettings);

            // get userId from gateway service
            if (this.options.getIsAliasingEnabled()) {
                context.setId(UserIdUtil.getUserId(context.getId(), serviceContainer));
                serviceContainer.setUuid(context.getId(), true);
            }
            serviceContainer.setUuid(uuid, false);
            SetAttributeAPI.setAttribute(attributeMap, context, serviceContainer);
        } catch (Exception exception) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "EXECUTION_FAILED", new HashMap<String, Object>() {{
                put("apiName", apiName);
                put("err", exception.getMessage());
                put("an", ApiEnum.SET_ATTRIBUTE.getValue());
            }});
        }
    }

    /**
     * Sets a single attribute for a user in the context provided.
     * This is an overloaded version that accepts individual key and value parameters.
     * @param key - The attribute key to be set
     * @param value - The attribute value to be set
     * @param context User context
     */
    public void setAttribute(String key, Object value, WingifyUserContext context) {
        Map<String, Object> attributeMap = new HashMap<>();
        attributeMap.put(key, value);
        setAttribute(attributeMap, context);
    }

    /**
     * Sends every queued event now and waits for the result.
     *
     * @return true when the send succeeded or nothing was queued; false when batching
     *         is not enabled or the send failed.
     */
    public boolean flushEvents() {
        // Account ID is only used for logging, so fall back to 0 if settings are missing
        int accountId = this.processedSettings != null ? this.processedSettings.getAccountId() : 0;
        BatchEventQueue batchEventQueue = this.wingifyBuilder.getBatchEventQueue();

        // Batching is off (disabled, gateway, or already shut down), so there is nothing to flush
        if (batchEventQueue == null) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "BATCHING_NOT_ENABLED", new HashMap<String, Object>() {{
                put("an", ApiEnum.FLUSH_EVENTS.getValue());
                put("accountId", accountId);
            }});
            return false;
        }

        // Log the queue size, then send everything and wait
        wingifyBuilder.getLoggerService().log(LogLevelEnum.DEBUG, String.format(
            "Flushing events for accountId: %d. Queue size: %d",
            accountId,
            batchEventQueue.getBatchQueue().size()
        ));
        return batchEventQueue.flushAllAndWait();
    }

    /**
     * Stops settings polling, detaches and closes the batch queue, then flushes the
     * queued events, retrying up to 3 times. Call it before the process exits so no
     * events are lost. A second call is a no-op.
     */
    public void shutdown() {
        try {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.DEBUG, "API_CALLED", new HashMap<String, Object>() {{
                put("apiName", ApiEnum.SHUTDOWN.getValue());
            }});

            // Only shut down once; later calls just log and return
            if (this.isShutdown) {
                wingifyBuilder.getLoggerService().log(LogLevelEnum.INFO, "SHUTDOWN_ALREADY_COMPLETED", new HashMap<String, Object>());
                return;
            }
            this.isShutdown = true;

            // Stop fetching settings in the background
            wingifyBuilder.stopPolling();

            // Batching is off, so there is nothing to flush
            BatchEventQueue batchEventQueue = wingifyBuilder.getBatchEventQueue();
            if (batchEventQueue == null) {
                wingifyBuilder.getLoggerService().log(LogLevelEnum.INFO, "SHUTDOWN_COMPLETED_WITHOUT_FLUSH", new HashMap<String, Object>());
                return;
            }

            // Detach first so events tracked from now on are sent on their own, then close the queue
            wingifyBuilder.setBatchEventQueue(null);
            batchEventQueue.close();

            // Send what is left; log an error if every attempt failed
            if (flushWithRetries(batchEventQueue)) {
                wingifyBuilder.getLoggerService().log(LogLevelEnum.INFO, "SHUTDOWN_COMPLETED_WITH_FLUSH", new HashMap<String, Object>());
            } else {
                wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "SHUTDOWN_FLUSH_FAILED", new HashMap<String, Object>() {{
                    put("attempts", Constants.SHUTDOWN_FLUSH_MAX_ATTEMPTS);
                    put("an", ApiEnum.SHUTDOWN.getValue());
                }});
            }
        } catch (Exception exception) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "EXECUTION_FAILED", new HashMap<String, Object>() {{
                put("apiName", ApiEnum.SHUTDOWN.getValue());
                put("err", exception.getMessage());
                put("an", ApiEnum.SHUTDOWN.getValue());
            }});
        }
    }

    /**
     * Flushes a queue, retrying with a growing wait (1s, then 2s) when a send fails.
     * Failed events are put back in the queue, so each attempt retries what is left.
     *
     * @param batchEventQueue The queue to flush.
     * @return true when the queue was fully sent within the allowed attempts, false otherwise.
     */
    private boolean flushWithRetries(BatchEventQueue batchEventQueue) {
        long delayMs = Constants.SHUTDOWN_FLUSH_RETRY_DELAY_MS;
        for (int attempt = 1; attempt <= Constants.SHUTDOWN_FLUSH_MAX_ATTEMPTS; attempt++) {
            if (batchEventQueue.flushAllAndWait()) {
                return true;
            }

            // Wait before the next attempt, doubling the wait each time
            if (attempt < Constants.SHUTDOWN_FLUSH_MAX_ATTEMPTS) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException interruptedException) {
                    // Someone wants this thread to stop, so give up retrying
                    Thread.currentThread().interrupt();
                    return false;
                }
                delayMs *= 2;
            }
        }
        return false;
    }

     /**
     * This method is used to update the settings on the WingifyClient instance
     * It validates the new settings and updates the processedSettings
     * @param newSettings New settings to be updated
     */
    private void updateSettingsOnWingifyClient(String newSettings) {
        try {
            if (newSettings == null || newSettings.isEmpty()) {
                throw new IllegalArgumentException("Settings cannot be empty");
            }
            // Read the new settings and update the processedSettings
            this.processedSettings = objectMapper.readValue(newSettings, Settings.class);
            // Check if the new settings are valid
            this.settings = newSettings;
            // Keep parsed settings in sync for sampling after webhook/poll updates
            this.wingifyBuilder.getSettingsManager().setProcessedSettings(this.processedSettings);
            if (this.validateSettings(this.processedSettings, ApiEnum.UPDATE_SETTINGS)) {
                // Process the new settings and update the client instance
                SettingsUtil.processSettings(this.processedSettings, this.wingifyBuilder.getLoggerService());
            }
        } catch (Exception exception) {
            throw new IllegalStateException(exception.getMessage());
        }
    }

    /**
     * This method is used to update the settings by fetching from server
     */
    public String updateSettings() {
        return this.updateSettings(true);
    }

    /**
     * This method is used to update the settings with provided settings string
     * @param settings New settings to be updated
     * @return String value containing the updated settings
     */
    public String updateSettings(String settings) {
        return this.updateSettings(settings, false);
    }

    /**
     * This method is used to update the settings with provided settings string and isViaWebhook flag
     * @param settings New settings to be updated
     * @param isViaWebhook Boolean value to indicate if the settings are being fetched via webhook
     * @return String value containing the updated settings
     */
    private String updateSettings(String settings, Boolean isViaWebhook) {
        String apiName = "updateSettings";
        try {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.DEBUG, "API_CALLED", new HashMap<String, Object>() {{
                put("apiName", apiName);
            }});

            if (settings == null || settings.isEmpty()) {
                wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "INVALID_SETTINGS_SCHEMA", new HashMap<String, Object>() {{
                    put("errors", "Settings object is null");
                    put("accountId", options.getAccountId().toString());
                    put("sdkKey", options.getSdkKey());
                    put("settings", "null");
                    put("an", ApiEnum.UPDATE_SETTINGS.getValue());
                }});
                return null;
            }
            
            // Update the settings on the WingifyClient instance
            this.updateSettingsOnWingifyClient(settings);
            wingifyBuilder.getLoggerService().log(LogLevelEnum.INFO, "SETTINGS_UPDATED", new HashMap<String, Object>() {{
                put("brand", LogMessageUtil.getBrand(options.getIsViaVWO()));
                put("apiName", apiName);
                put("isViaWebhook", isViaWebhook.toString());
            }});
            return settings;
        } catch (Exception exception) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "UPDATING_CLIENT_INSTANCE_FAILED_WHEN_WEBHOOK_TRIGGERED", new HashMap<String, Object>() {{
                put("brand", LogMessageUtil.getBrand(options.getIsViaVWO()));
                put("apiName", apiName);
                put("err", exception.getMessage());
                put("isViaWebhook", isViaWebhook.toString());
                put("an", ApiEnum.UPDATE_SETTINGS.getValue());
            }});
            return null;
        }
    }

    /**
     * This method is used to update the settings
     * @param isViaWebhook Boolean value to indicate if the settings are being fetched via webhook
     */
    public String updateSettings(Boolean isViaWebhook) {
        String apiName = "updateSettings";
        try {
            // Fetch the new settings from the server
            this.settings = this.wingifyBuilder.getSettingsManager().fetchSettings(isViaWebhook);
            return this.updateSettings(this.settings, isViaWebhook);
        } catch (Exception exception) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "UPDATING_CLIENT_INSTANCE_FAILED_WHEN_WEBHOOK_TRIGGERED", new HashMap<String, Object>() {{
                put("brand", LogMessageUtil.getBrand(options.getIsViaVWO()));
                put("apiName", apiName);
                put("isViaWebhook", isViaWebhook.toString());
                put("err", exception.getMessage());
                put("an", ApiEnum.UPDATE_SETTINGS.getValue());
            }});
            return null;
        }
    }


    /**
     * This method is used to validate the settings
     * @param settings Settings to be validated
     * @return Boolean value indicating if the settings are valid
     */
    private Boolean validateSettings(Settings processedSettings, ApiEnum apiEnum) {
        try {
            if (processedSettings == null) {
                wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "INVALID_SETTINGS_SCHEMA", new HashMap<String, Object>() {{
                    put("errors", "Settings object is null");
                    put("accountId", options.getAccountId().toString());
                    put("sdkKey", options.getSdkKey());
                    put("settings", "null");
                    put("an", apiEnum.getValue());
                }});
                return false;
            }
            SettingsSchema validationResult = new SettingsSchema().validateSettings(processedSettings);
            if (!validationResult.isValid()) {
                wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "INVALID_SETTINGS_SCHEMA", new HashMap<String, Object>() {{
                    put("errors", validationResult.getErrorsAsString());
                    put("accountId", options.getAccountId().toString());
                    put("sdkKey", options.getSdkKey());
                    put("settings", settings);
                    put("an", apiEnum.getValue());
                }});
                return false;
            }
            return true;
        } catch (Exception exception) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "INVALID_SETTINGS_SCHEMA", new HashMap<String, Object>() {{
                put("errors", exception.getMessage());
                put("accountId", options.getAccountId().toString());
                put("sdkKey", options.getSdkKey());
                put("settings", settings);
                put("an", apiEnum.getValue());
            }});
            return false;
        }
    }

    /**
     * This method is used to set the alias for a given user id
     * @param userId User id to be aliased
     * @param aliasId Alias id to be set for the user id
     * @return Boolean value indicating if the alias was set successfully
     */
    public Boolean setAlias(String userId, String aliasId) {
        String apiName = "setAlias";
        try {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.DEBUG, "API_CALLED", new HashMap<String, Object>() {{
                put("apiName", apiName);
            }});

            // check if aliasing is enabled
            if (!this.options.getIsAliasingEnabled()) {
                throw new IllegalArgumentException("Aliasing is not enabled");
            }

            // check if gateway service is provided
            if (!wingifyBuilder.getSettingsManager().isGatewayServiceProvided) {
                throw new IllegalArgumentException("Gateway service is not provided");
            }

            // check if user id is provided
            if (userId == null || userId.isEmpty()) {
                throw new IllegalArgumentException("User ID is required");
            }

            // check if alias id is provided
            if (aliasId == null || aliasId.isEmpty() || aliasId.trim().isEmpty()) {
                throw new IllegalArgumentException("Alias ID is required");
            }

            // remove whitespaces from alias id
            aliasId = aliasId.trim().replaceAll("\\s+", "");

            // trim userId
            userId = userId.trim();

            // check if user id and alias id are the same
            if (userId.equals(aliasId)) {
                throw new IllegalArgumentException("User ID and Alias ID cannot be the same");
            }

            // create Service Container instance
            ServiceContainer serviceContainer = new ServiceContainer(userId, this.wingifyBuilder.getLoggerService(), this.wingifyBuilder.getSettingsManager(), this.options, wingifyBuilder.getBatchEventQueue(), this.processedSettings);

            // set alias on gateway service
            return AliasingUtil.setAlias(userId, aliasId, serviceContainer);
        } catch (Exception exception) {
            wingifyBuilder.getLoggerService().log(LogLevelEnum.ERROR, "EXECUTION_FAILED", new HashMap<String, Object>() {{
                put("apiName", apiName);
                put("err", exception.getMessage());
                put("an", ApiEnum.SET_ALIAS.getValue());
            }});
            return false;
        }
    }

    /**
     * This overloaded method is used to set the alias for a given user id
     * @param context User context
     * @param aliasId Alias id to be set for the user id
     * @return Boolean value indicating if the alias was set successfully
     */
    public Boolean setAlias(WingifyUserContext context, String aliasId) {
        return setAlias(context.getId(), aliasId);
    }

    /**
     * This method is used to get the UUID from the context
     * @param context User context
     * @param apiName API name
     * @return String value containing the UUID
     */
    private String getUUIDFromContext(WingifyUserContext context, String apiName) {
        if (this.processedSettings.isWebConnectivityEnabled()) {
            // if web connectivity is enabled, check if context.id is a valid web UUID
            if (UUIDUtils.isWebUuid(context.getId())) {
                // if context.id is a valid web UUID, set it as uuid
                wingifyBuilder.getLoggerService().log(LogLevelEnum.DEBUG, "WEB_UUID_FOUND", new HashMap<String, Object>() {{
                    put("brand", LogMessageUtil.getBrand(options.getIsViaVWO()));
                    put("apiName", apiName);
                    put("uuid", context.getId());
                }});
                return context.getId();
            } else {
                if (context.isUseIdForWeb() == true) {
                    throw new IllegalArgumentException("UUID passed in context.id is not a valid UUID");
                }
                // if context?.useIdForWeb is false, fallback to server‑side UUID derivation
                return UUIDUtils.getUUID(context.getId(), this.processedSettings.getAccountId().toString());
            }
        }
        // if web connectivity is disabled, fallback to server‑side UUID derivation
        return UUIDUtils.getUUID(context.getId(), this.processedSettings.getAccountId().toString());
    }
}