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
package com.wingify.utils;

import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.wingify.ServiceContainer;
import com.wingify.WingifyClient;
import com.wingify.constants.Constants;
import com.wingify.enums.ApiEnum;
import com.wingify.enums.CampaignTypeEnum;
import com.wingify.enums.EventEnum;
import com.wingify.enums.HeadersEnum;
import com.wingify.enums.UrlEnum;
import com.wingify.models.request.Event;
import com.wingify.models.request.EventArchData;
import com.wingify.models.request.EventArchPayload;
import com.wingify.models.request.EventArchQueryParams.RequestQueryParams;
import com.wingify.models.request.EventArchQueryParams.SettingsQueryParams;
import com.wingify.models.request.Props;
import com.wingify.models.request.visitor.Visitor;
import com.wingify.models.BatchEventData;
import com.wingify.models.user.RetryConfig;
import com.wingify.models.user.WingifyInitOptions;
import com.wingify.models.user.WingifyUserContext;
import com.wingify.packages.logger.enums.LogLevelEnum;
import com.wingify.packages.network_layer.manager.NetworkManager;
import com.wingify.packages.network_layer.models.RequestModel;
import com.wingify.packages.network_layer.models.ResponseModel;
import com.wingify.services.SettingsManager;

public class NetworkUtil {

    /**
     * Creates the query parameters for the settings API.
     * @param apikey  The sdk key of the account.
     * @param accountId The ID of the account.
     * @return
     */
    public Map<String, String> getSettingsPath(String apikey, Integer accountId) {
        SettingsQueryParams settingsQueryParams = new SettingsQueryParams(apikey, generateRandom(), accountId.toString());
        return settingsQueryParams.getQueryParams();
    }

    /**
     * Creates the base properties for the event arch APIs.
     * @param settingsManager The settings manager containing configuration.
     * @param eventName  The name of the event.
     * @param visitorUserAgent  The user agent of the user.
     * @param ipAddress  The IP address of the user.
     * @return
     */
    public static Map<String, String> getEventsBaseProperties(SettingsManager settingsManager, String eventName, String visitorUserAgent, String ipAddress) {
        RequestQueryParams requestQueryParams = new RequestQueryParams(
            eventName,
            settingsManager.accountId.toString(),
            settingsManager.sdkKey,
            visitorUserAgent,
            ipAddress
        );
        return requestQueryParams.getQueryParams();
    }

    /**
     * Creates the base properties for the event arch APIs.
     * This is used for usage stats events.
     * @param settingsManager The settings manager containing configuration.
     * @param eventName  The name of the event.
     * @param visitorUserAgent  The user agent of the user.
     * @param ipAddress  The IP address of the user.
     * @param usageStatsAccountId  The account ID of the usage stats account.
     * @return
     */
    public static Map<String, String> getEventsBaseProperties(SettingsManager settingsManager, String eventName, String visitorUserAgent, String ipAddress, Integer usageStatsAccountId) {
        RequestQueryParams requestQueryParams = new RequestQueryParams(
            eventName,
            usageStatsAccountId.toString(),
            settingsManager.sdkKey,
            visitorUserAgent,
            ipAddress
        );
        return requestQueryParams.getQueryParams();
    }

    /**
     * Creates the base payload for the event arch APIs.
     * @param settingsManager The settings manager containing configuration.
     * @param userId  The ID of the user.
     * @param sessionId The session ID.
     * @param eventName The name of the event.
     * @param visitorUserAgent The user agent of the user.
     * @param ipAddress The IP address of the user.
     * @return
     */
    public static EventArchPayload getEventBasePayload(SettingsManager settingsManager, String userId, long sessionId, String eventName, String visitorUserAgent, String ipAddress) {
        String uuid = UUIDUtils.getUUID(userId, settingsManager.accountId.toString());
        EventArchData eventArchData = new EventArchData();
        eventArchData.setMsgId(generateMsgId(uuid));
        eventArchData.setVisId(uuid);
        eventArchData.setSessionId(sessionId);
        setOptionalVisitorData(eventArchData, visitorUserAgent, ipAddress);

        Event event = createEvent(settingsManager.sdkKey, eventName, settingsManager.getSdkName());
        eventArchData.setEvent(event);

        Visitor visitor = createVisitor(settingsManager.sdkKey);
        eventArchData.setVisitor(visitor);

        EventArchPayload eventArchPayload = new EventArchPayload();
        eventArchPayload.setD(eventArchData);
        return eventArchPayload;
    }

    /**
     * Creates the base payload for the event arch APIs.
     * This is used for usage stats events.
     * @param settingsManager The settings manager containing configuration.
     * @param userId  The ID of the user.
     * @param sessionId The session ID.
     * @param eventName The name of the event.
     * @param visitorUserAgent The user agent of the user.
     * @param ipAddress The IP address of the user.
     * @param usageStatsAccountId The account ID of the usage stats account.
     * @return
     */
    public static EventArchPayload getEventBasePayload(SettingsManager settingsManager, String userId, long sessionId, String eventName, String visitorUserAgent, String ipAddress, Integer usageStatsAccountId) {
        String uuid = UUIDUtils.getUUID(userId, usageStatsAccountId.toString());
        EventArchData eventArchData = new EventArchData();
        eventArchData.setMsgId(generateMsgId(uuid));
        eventArchData.setVisId(uuid);
        eventArchData.setSessionId(sessionId);
        setOptionalVisitorData(eventArchData, visitorUserAgent, ipAddress);

        Event event = createEvent(settingsManager.sdkKey, eventName, settingsManager.getSdkName());
        eventArchData.setEvent(event);

        EventArchPayload eventArchPayload = new EventArchPayload();
        eventArchPayload.setD(eventArchData);
        return eventArchPayload;
    }

    /**
     * Sets the optional visitor data for the event arch APIs.
     * @param eventArchData The event model containing the event data.
     * @param visitorUserAgent The user agent of the user.
     * @param ipAddress The IP address of the user.
     */
    private static void setOptionalVisitorData(EventArchData eventArchData, String visitorUserAgent, String ipAddress) {
        if (visitorUserAgent != null && !visitorUserAgent.isEmpty()) {
            eventArchData.setVisitor_ua(visitorUserAgent);
        }

        if (ipAddress != null && !ipAddress.isEmpty()) {
            eventArchData.setVisitor_ip(ipAddress);
        }
    }

    /**
     * Creates the event model for the event arch APIs.
     * @param sdkKey The SDK key.
     * @param eventName The name of the event.
     * @return The event model.
     */
    private static Event createEvent(String sdkKey, String eventName, String sdkName) {
        Event event = new Event();
        Props props = createProps(sdkKey, sdkName);
        event.setProps(props);
        event.setName(eventName);
        event.setTime(Calendar.getInstance().getTimeInMillis());
        return event;
    }

    /**
     * Creates the visitor model for the event arch APIs.
     * @param sdkKey The SDK key.
     * @param sdkName The SDK name.
     * @return The props model.
     */
    private static Props createProps(String sdkKey, String sdkName) {
        Props props = new Props();
        props.setSdkName(sdkName);
        props.setSdkVersion(Constants.SDK_VERSION);
        props.setEnvKey(sdkKey);
        return props;
    }

    /**
     * Creates the visitor model for the event arch APIs.
     * @param sdkKey The SDK key.
     * @return The visitor model.
     */
    private static Visitor createVisitor(String sdkKey) {
        Visitor visitor = new Visitor();
        Map<String, Object> visitorProps = new HashMap<>();
        visitorProps.put(Constants.WINGIFY_FS_ENVIRONMENT, sdkKey);
        visitor.setProps(visitorProps);
        return visitor;
    }

    /**
     * Returns the payload data for the track user API.
     * @param serviceContainer  The service container containing configuration.
     * @param eventName  The name of the event.
     * @param campaignId The ID of the campaign.
     * @param variationId  The ID of the variation.
     * @param context  The user context model containing user-specific data.
     * @return
     */
    public static EventArchPayload getTrackUserPayloadData(ServiceContainer serviceContainer, String eventName, Integer campaignId, Integer variationId, WingifyUserContext context) {
        EventArchPayload properties = getEventBasePayload(serviceContainer.getSettingsManager(), context.getId(), context.getSessionId(), eventName, context.getUserAgent(), context.getIpAddress());
        properties.getD().getEvent().getProps().setId(campaignId);
        properties.getD().getEvent().getProps().setVariation(variationId.toString());
        properties.getD().getEvent().getProps().setIsFirst(1);

        if (serviceContainer.getUuid() != null && !serviceContainer.getUuid().isEmpty()) {
            properties.getD().setMsgId(generateMsgId(serviceContainer.getUuid()));
            properties.getD().setVisId(serviceContainer.getUuid());
        }
        
        if (UsageStatsUtil.getInstance().getUsageStats() != null && !UsageStatsUtil.getInstance().getUsageStats().isEmpty()) {
            properties.getD().getEvent().getProps().setWingifyMeta(UsageStatsUtil.getInstance().getUsageStats());
        }

        addPostSegmentationVariablesToVisitorProps(properties, context);

        serviceContainer.getLoggerService().log(LogLevelEnum.DEBUG, "IMPRESSION_FOR_TRACK_USER", new HashMap<String, Object>() {
            {
                put("accountId", serviceContainer.getSettingsManager().accountId.toString());
                put("userId", context.getId());
                put("campaignId", campaignId.toString());
            }
        });
        return properties;
    }

    /**
     * Copies the keys registered for post-segmentation onto the visitor properties of the payload,
     * so Wingify reports can be segmented on those values after the impression is recorded.
     *
     * @param payload The event payload whose visitor properties are updated.
     * @param context The user context holding the registered keys and their values.
     */
    private static void addPostSegmentationVariablesToVisitorProps(EventArchPayload payload, WingifyUserContext context) {
        // if there are no post segmentation variables or the visitor properties are not set, return.
        List<String> postSegmentationVariables = context.getPostSegmentationVariables();
        if (postSegmentationVariables == null || postSegmentationVariables.isEmpty() || payload.getD().getVisitor() == null) {
            return;
        }
     
        Map<String, ?> customVariables = context.getCustomVariables();
        Map<String, ?> customAttributes = context.getCustomAttributes();
        Map<String, Object> visitorProps = payload.getD().getVisitor().getProps();

        for (String key : postSegmentationVariables) {
            // a custom variable wins over a custom attribute when the same key is present in both
            if (customVariables != null && customVariables.containsKey(key)) {
                visitorProps.put(key, customVariables.get(key));
            } else if (customAttributes != null && customAttributes.containsKey(key)) {
                visitorProps.put(key, customAttributes.get(key));
            }
        }
    }

    /**
     * Constructs the payload for explicit usage tracking event.
     * @param serviceContainer The service container containing configuration.
     * @param eventName The name of the event.
     * @param context The user context model.
     * @return The constructed payload with required fields.
     */
    public static EventArchPayload getUsageTrackingPayloadData(ServiceContainer serviceContainer, String eventName, WingifyUserContext context) {
        EventArchPayload properties = getEventBasePayload(serviceContainer.getSettingsManager(), context.getId(), context.getSessionId(), eventName, context.getUserAgent(), context.getIpAddress());
        
        if (serviceContainer.getUuid() != null && !serviceContainer.getUuid().isEmpty()) {
            properties.getD().setMsgId(generateMsgId(serviceContainer.getUuid()));
            properties.getD().setVisId(serviceContainer.getUuid());
        }

        // Set vwoMeta (Usage Stats) if available
        if (UsageStatsUtil.getInstance().getUsageStats() != null && !UsageStatsUtil.getInstance().getUsageStats().isEmpty()) {
            properties.getD().getEvent().getProps().setWingifyMeta(UsageStatsUtil.getInstance().getUsageStats());
        }

        // Ensure id and variation are NOT set
        properties.getD().getEvent().getProps().setId(null);
        properties.getD().getEvent().getProps().setVariation(null);
        properties.getD().getEvent().getProps().setIsFirst(null);
        
        // Log that the payload has been constructed
        serviceContainer.getLoggerService().log(LogLevelEnum.DEBUG, "IMPRESSION_FOR_USAGE_TRACKING", new HashMap<String, Object>() {
            {
                put("accountId", serviceContainer.getSettingsManager().accountId.toString());
                put("userId", context.getId());
                put("brand", LogMessageUtil.getBrand(serviceContainer.getWingifyInitOptions().getIsViaVWO()));
            }
        });
        return properties;
    }

    /**
     * Returns the payload data for the goal API.
     * @param serviceContainer  The service container containing configuration.
     * @param eventName  The name of the event.
     * @param context  The user context model containing user-specific data.
     * @param eventProperties event properties for the event
     * @return  Map containing the payload data.
     */
    public static EventArchPayload getTrackGoalPayloadData(ServiceContainer serviceContainer, String eventName, WingifyUserContext context, Map<String, ?> eventProperties) {
        EventArchPayload properties = getEventBasePayload(serviceContainer.getSettingsManager(), context.getId(), context.getSessionId(), eventName, context.getUserAgent(), context.getIpAddress());
        properties.getD().getEvent().getProps().setIsCustomEvent(true);
        if (serviceContainer.getUuid() != null && !serviceContainer.getUuid().isEmpty()) {
            properties.getD().setMsgId(generateMsgId(serviceContainer.getUuid()));
            properties.getD().setVisId(serviceContainer.getUuid());
        }
        addCustomEventProperties(properties, (Map<String, Object>) eventProperties);
        serviceContainer.getLoggerService().log(LogLevelEnum.DEBUG, "IMPRESSION_FOR_TRACK_GOAL", new HashMap<String, Object>() {
            {
                put("eventName", eventName);
                put("accountId", serviceContainer.getSettingsManager().accountId.toString());
                put("userId", context.getId());
            }
        });
        return properties;
    }

    /**
     * Adds custom event properties to the payload.
     * @param properties The payload data for the event.
     * @param eventProperties The custom event properties to add.
     */
    private static void addCustomEventProperties(EventArchPayload properties, Map<String, Object> eventProperties) {
        if (eventProperties != null) {
            properties.getD().getEvent().getProps().setAdditionalProperties(eventProperties);
        }
    }

    /**
     * Returns the payload data for the attribute API.
     * @param serviceContainer  The service container containing configuration.
     * @param eventName The name of the event.
     * @param context The user context model containing user-specific data.
     * @param attributeMap - Map of attribute key and value to be set
     * @return
     */
    public static EventArchPayload getAttributePayloadData(ServiceContainer serviceContainer, String eventName, WingifyUserContext context, Map<String, Object> attributeMap) {
        EventArchPayload properties = getEventBasePayload(serviceContainer.getSettingsManager(), context.getId(), context.getSessionId(), eventName, context.getUserAgent(), context.getIpAddress());
        properties.getD().getEvent().getProps().setIsCustomEvent(true);
        properties.getD().getVisitor().getProps().putAll(attributeMap);
        if (serviceContainer.getUuid() != null && !serviceContainer.getUuid().isEmpty()) {
            properties.getD().setMsgId(generateMsgId(serviceContainer.getUuid()));
            properties.getD().setVisId(serviceContainer.getUuid());
        }
        serviceContainer.getLoggerService().log(LogLevelEnum.DEBUG, "IMPRESSION_FOR_SYNC_VISITOR_PROP", new HashMap<String, Object>() {
            {
                put("eventName", eventName);
                put("accountId", serviceContainer.getSettingsManager().accountId.toString());
                put("userId", context.getId());
            }
        });
        return properties;
    }

    /**
     * Sends a POST request to the VWO server.
     * @param properties The properties required for the request.
     * @param payload  The payload data for the request.
     * @param context The user context model containing user-specific data.
     * @param featureInfo The feature information.
     */
    public static void sendPostApiRequest(ServiceContainer serviceContainer, Map<String, String> properties, EventArchPayload payload, WingifyUserContext context, Map<String, Object> featureInfo) {
        try {
            NetworkManager.getInstance().attachClient();
            String eventName = properties.get("en");
            Map<String, String> headers = createHeaders(context.getUserAgent(), context.getIpAddress());

            Map<String, Object> payloadMap = WingifyClient.objectMapper.convertValue(payload, Map.class);
            payloadMap = removeNullValues(payloadMap);
            RequestModel request = new RequestModel(serviceContainer.getSettingsManager().getCollectorHostname(), "POST", serviceContainer.getEndpointWithCollectionPrefix(UrlEnum.EVENTS.getUrl()), properties, payloadMap, headers, serviceContainer.getSettingsManager().protocol, serviceContainer.getSettingsManager().port);
            request.setRetryConfig(NetworkManager.getInstance().getRetryConfig());
            
            final Map<String, Object> finalPayloadMap = payloadMap;
            
            // Determine apiName and extraData for debug events
            String apiName;
            String extraDataForMessage;
            if (EventEnum.WINGIFY_VARIATION_SHOWN.getValue().equals(eventName)) {
                apiName = ApiEnum.GET_FLAG.getValue();
                if (featureInfo != null) {
                    String campaignType = featureInfo.get("campaignType") != null ? featureInfo.get("campaignType").toString() : "";
                    if (campaignType.equals(CampaignTypeEnum.ROLLOUT.getValue()) || campaignType.equals(CampaignTypeEnum.PERSONALIZE.getValue())) {
                        extraDataForMessage = "feature: " + featureInfo.get("featureKey") + ", rule: " + featureInfo.get("variationName");
                    } else {
                        extraDataForMessage = "feature: " + featureInfo.get("featureKey") + ", rule: " + featureInfo.get("campaignKey") + " and variation: " + featureInfo.get("variationName");
                    }
                } else {
                    extraDataForMessage = "event: " + eventName;
                }
            } else if (EventEnum.WINGIFY_SYNC_VISITOR_PROP.getValue().equals(eventName)) {
                apiName = ApiEnum.SET_ATTRIBUTE.getValue();
                extraDataForMessage = ApiEnum.SET_ATTRIBUTE.getValue();
            } else {
                apiName = ApiEnum.TRACK_EVENT.getValue();
                extraDataForMessage = "event: " + eventName;
            }
            
            final String finalApiName = apiName;
            final String finalExtraData = extraDataForMessage;
            
            NetworkManager.getInstance().getExecutorService().execute(() -> {
                try {
                    ResponseModel response = NetworkManager.getInstance().post(request);
                    if (response != null && response.getStatusCode() >= Constants.HTTP_OK && response.getStatusCode() < Constants.HTTP_MULTIPLE_CHOICES) {
                        // Check if there were retries - send debug event
                        if (response.getTotalAttempts() > 0) {
                            Map<String, Object> debugEventProps = DebuggerServiceUtil.createNetWorkAndRetryDebugEvent(
                                response,
                                finalPayloadMap,
                                finalApiName,
                                finalExtraData
                            );
                            DebuggerServiceUtil.sendDebugEventToWingify(serviceContainer.getSettingsManager(), debugEventProps);
                        }
                        UsageStatsUtil.getInstance().clearUsageStats();
                        serviceContainer.getLoggerService().log(LogLevelEnum.DEBUG, "NETWORK_CALL_SUCCESS", new HashMap<String, Object>() {
                            {
                                put("eventName", eventName);
                                put("accountId", serviceContainer.getSettingsManager().accountId.toString());
                                put("userId", context.getId());
                            }
                        });
                    } else {
                        // Failure - send debug event
                        Map<String, Object> debugEventProps = DebuggerServiceUtil.createNetWorkAndRetryDebugEvent(
                            response,
                            finalPayloadMap,
                            finalApiName,
                            finalExtraData
                        );
                        DebuggerServiceUtil.sendDebugEventToWingify(serviceContainer.getSettingsManager(), debugEventProps);
                        serviceContainer.getLoggerService().log(LogLevelEnum.ERROR, "NETWORK_CALL_EXCEPTION", new HashMap<String, Object>() {
                            {
                                put("extraData", "event: " + eventName);
                                put("accountId", serviceContainer.getSettingsManager().accountId.toString());
                                put("err", response != null && response.getError() != null ? response.getError().getMessage() : "Unknown error");
                            }
                        }, false);
                    }
                } catch (Exception exception) {
                    serviceContainer.getLoggerService().log(LogLevelEnum.ERROR, "NETWORK_CALL_EXCEPTION", new HashMap<String, Object>() {
                        {
                            put("extraData", "event: " + eventName);
                            put("accountId", serviceContainer.getSettingsManager().accountId.toString());
                            put("err", exception.getMessage());
                        }
                    }, false);
                }
            });
        } catch (Exception exception) {
            serviceContainer.getLoggerService().log(LogLevelEnum.ERROR, "NETWORK_CALL_EXCEPTION", new HashMap<String, Object>() {
                {
                    put("extraData", "event: " + payload.getD().getEvent().getName());
                    put("accountId", serviceContainer.getSettingsManager().accountId.toString());
                    put("err", exception.toString());
                    putAll(serviceContainer.getDebuggerService().getStandardDebugProps());
                }
            });
        }
    }

    /**
     * Sends a batch POST request to the VWO server with the specified payload and account details.
     * The caller decides what to do with the result (retry, callback, logging).
     *
     * @param settingsManager The settings manager that provides the collector host, protocol, port, and prefix.
     * @param payload         The payload data to be sent in the request body. This can include event-related information.
     * @param accountId       The account ID to associate with the request, used as a query parameter.
     * @param sdkKey          The API key to authenticate the request in the headers.
     * @return The server response, or null if the request could not be built.
     */
    public static ResponseModel sendPostBatchRequest(SettingsManager settingsManager, Object payload, int accountId, String sdkKey) {
        // Create the batch payload
        Map<String, Object> batchPayload = new HashMap<>();
        batchPayload.put("ev", payload);

        // Create the query parameters
        Map<String, String> query = new HashMap<>();
        query.put("a", String.valueOf(accountId));
        query.put("env", sdkKey);

        String endpoint = UrlEnum.BATCH_EVENTS.getUrl();
        if (settingsManager.collectionPrefix != null && !settingsManager.collectionPrefix.isEmpty()) {
            endpoint = "/" + settingsManager.collectionPrefix + endpoint;
        }

        // Create the request model
        RequestModel requestModel = new RequestModel(
                settingsManager.getCollectorHostname(),
                "POST",
                endpoint,
                query,
                batchPayload,
                new HashMap<String, String>() {{
                    put("Authorization", sdkKey);
                    put("Content-Type", "application/json");
                }},
                settingsManager.protocol,
                settingsManager.port
        );
        requestModel.setRetryConfig(NetworkManager.getInstance().getRetryConfig());

        // Send and return the response so the batch queue can read the status code
        return NetworkManager.getInstance().post(requestModel);
    }

    /**
     * Sends a messaging event to the VWO server.
     * @param settingsManager The settings manager containing configuration.
     * @param properties The properties required for the request.
     * @param payload The payload data for the request.
     */
    public static void sendEventDirectlyToDacdn(SettingsManager settingsManager, Map<String, String> properties, Map<String, Object> payload, String eventName) {
        NetworkManager.getInstance().attachClient();
        Map<String, String> headers = createHeaders(null, null);
        payload = removeNullValues(payload);

        String endpoint = UrlEnum.EVENTS.getUrl();
        if (settingsManager.collectionPrefix != null && !settingsManager.collectionPrefix.isEmpty()) {
            endpoint = "/" + settingsManager.collectionPrefix + endpoint;
        }

        RequestModel request = new RequestModel(settingsManager.getCollectorHostname(), "POST", endpoint, properties, payload, headers, settingsManager.protocol, settingsManager.port);
        // Disable retry for debugger events to avoid infinite loops
        if (eventName.equals(EventEnum.WINGIFY_DEBUGGER_EVENT.getValue())) {
            RetryConfig noRetryConfig = new RetryConfig(false, 0, 0, 2);
            request.setRetryConfig(noRetryConfig);
        } else {
            request.setRetryConfig(NetworkManager.getInstance().getRetryConfig());
        }
        
        NetworkManager.getInstance().getExecutorService().execute(() -> {
            try {
                ResponseModel response = NetworkManager.getInstance().post(request);
                if (response != null && response.getStatusCode() >= Constants.HTTP_OK && response.getStatusCode() < Constants.HTTP_MULTIPLE_CHOICES) {
                    UsageStatsUtil.getInstance().clearUsageStats();
                } else {
                    if (!eventName.equals(EventEnum.WINGIFY_DEBUGGER_EVENT.getValue())) {
                        settingsManager.loggerService.log(LogLevelEnum.ERROR, "NETWORK_CALL_EXCEPTION", new HashMap<String, Object>() {
                            {
                                put("extraData", "event: " + eventName);
                                put("accountId", settingsManager.accountId.toString());
                                put("err", response.getError().getMessage());
                            }
                        });
                    }
                }
            } catch (Exception exception) {
                if (!eventName.equals(EventEnum.WINGIFY_DEBUGGER_EVENT.getValue())) {
                    settingsManager.loggerService.log(LogLevelEnum.ERROR, "NETWORK_CALL_EXCEPTION", new HashMap<String, Object>() {
                        {
                            put("extraData", "event: " + eventName);
                        put("accountId", settingsManager.accountId.toString());
                        put("err", exception.getMessage());
                        }
                    });
                }
            }
        });
    }

    /**
     * Removes null values from the map. If the value is a map, recursively removes null values from the nested map.
     * @param originalMap The map containing null/non-null values
     * @return  Map containing non-null values.
     */
    public static Map<String, Object> removeNullValues(Map<String, Object> originalMap) {
        Map<String, Object> cleanedMap = new LinkedHashMap<>();

        for (Map.Entry<String, Object> entry : originalMap.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Map) {
                // Recursively remove null values from nested maps
                value = removeNullValues((Map<String, Object>) value);
            }
            if (value != null) {
                cleanedMap.put(entry.getKey(), value);
            }
        }

        return cleanedMap;
    }

    /**
     * Generates the UUID for the user.
     * @return The UUID for the user.
     */
    private static String generateRandom() {
        return Double.toString(Math.random());
    }

    /**
     * Generates a message ID for the event. The message ID is a combination of the UUID and the current timestamp.
     * @param uuid The UUID of the user.
     * @return The message ID.
     */
    private static String generateMsgId(String uuid) {
        return uuid + "-" + FunctionUtil.getCurrentUnixTimestampInMillis();
    }

    /**
     * Creates the headers for the request. Adds the user agent and IP address to the headers if they are not null or empty.
     * @param userAgent The user agent of the user.
     * @param ipAddress The IP address of the user.
     * @return Map containing the headers.
     */
    private static Map<String, String> createHeaders(String userAgent, String ipAddress) {
        Map<String, String> headers = new HashMap<>();
        if (userAgent != null && !userAgent.isEmpty()) headers.put(HeadersEnum.USER_AGENT.getHeader(), userAgent);
        if (ipAddress != null && !ipAddress.isEmpty()) headers.put(HeadersEnum.IP.getHeader(), ipAddress);
        return headers;
    }

    /**
     * Constructs the payload for SDK init called event.
     * @param settingsManager The settings manager containing configuration.
     * @param eventName The name of the event.
     * @return The constructed payload with required fields.
     */
    public static Map<String, Object> getSdkInitEventPayload(SettingsManager settingsManager, String eventName) {
        // Get settings and create user ID
        String userId = settingsManager.accountId.toString() + "_" + settingsManager.sdkKey;
        EventArchPayload properties = getEventBasePayload(settingsManager, userId, FunctionUtil.generateSessionId(), eventName, null, null);
        // Set the required fields as specified
        properties.getD().getEvent().getProps().setEnvKey(settingsManager.sdkKey);
        properties.getD().getEvent().getProps().setProduct(Constants.FME);

        Map<String, Object> data = new HashMap<>();
        data.put("isSDKInitialized", true);
        properties.getD().getEvent().getProps().setData(data);

        // Convert to Map and return
        Map<String, Object> payload = WingifyClient.objectMapper.convertValue(properties, Map.class);
        return removeNullValues(payload);
    }

    /**
     * Constructs the payload for debugger event.
     * @param settingsManager The settings manager containing configuration.
     * @param eventProps The properties for the event.
     * @return The constructed payload with required fields.
     */
    public static Map<String, Object> getDebuggerEventPayload(SettingsManager settingsManager, Map<String, Object> eventProps) {
        String userId = UUIDUtils.getUUID(settingsManager.accountId.toString() + "_" + settingsManager.sdkKey, settingsManager.sdkKey);
        // Get settings and create user ID
        EventArchPayload payload = getEventBasePayload(settingsManager, userId, FunctionUtil.generateSessionId(), EventEnum.WINGIFY_DEBUGGER_EVENT.getValue(), null, null);
        if (eventProps.containsKey("uuid")) {
            String uuid = (String) eventProps.get("uuid");
            payload.getD().setMsgId(generateMsgId(uuid));
            payload.getD().setVisId(uuid);
        } else {
            eventProps.put("uuid", userId);
        }

        if (eventProps.containsKey("sId")) {
            Long sessionId = (Long) eventProps.get("sId");
            payload.getD().setSessionId(sessionId);
        } else {
            eventProps.put("sId", payload.getD().getSessionId());
        }

        eventProps.put("a", settingsManager.accountId.toString());
        eventProps.put("product", Constants.FME);
        eventProps.put("sn", settingsManager.getSdkName());
        eventProps.put("sv", Constants.SDK_VERSION);
        eventProps.put("eventId", UUIDUtils.getRandomUUID(settingsManager.sdkKey));

        Props props = new Props();
        props.setWingifyMeta(eventProps);
        payload.getD().getEvent().setProps(props);

        // Convert to Map and return
        Map<String, Object> payloadMap = WingifyClient.objectMapper.convertValue(payload, Map.class);
        return removeNullValues(payloadMap);
    }

    /**
     * Creates payload for holdout variation shown event.
     * @param serviceContainer - The service container containing configuration.
     * @param holdoutId - The holdout ID (used as campaignId).
     * @param variationId - The variation ID (1 if IN holdout, 2 if NOT IN holdout).
     * @param context - The user context model containing user-specific data.
     * @param featureId - The feature ID.
     * @return The holdout payload data.
     */
    public static EventArchPayload createHoldoutPayload(
            ServiceContainer serviceContainer,
            Integer holdoutId,
            Integer variationId,
            WingifyUserContext context,
            Integer featureId
    ) {
        EventArchPayload properties = getEventBasePayload(
                serviceContainer.getSettingsManager(),
                context.getId(),
                context.getSessionId(),
                EventEnum.WINGIFY_VARIATION_SHOWN.getValue(),
                context.getUserAgent(),
                context.getIpAddress()
        );

        properties.getD().getEvent().getProps().setId(holdoutId);
        properties.getD().getEvent().getProps().setVariation(variationId.toString());
        properties.getD().getEvent().getProps().setIsFirst(1);
        properties.getD().getEvent().getProps().setfId(featureId);

        // holdout impressions are variation shown events too, so registered keys ride along on visitor props
        addPostSegmentationVariablesToVisitorProps(properties, context);

        return properties;
    }

    /**
     * Constructs the payload for usage stats called event.
     * @param settingsManager The settings manager containing configuration.
     * @param eventName The name of the event.
     * @param usageStatsAccountId The account ID of the usage stats account.
     * @param settingsFetchTime Time taken to fetch settings in milliseconds (can be null).
     * @param sdkInitTime Time taken to initialize the SDK in milliseconds (can be null).
     * @param initOptions SDK initialization options included as initConfig for observability.
     * @return The constructed payload with required fields.
     */
    public static Map<String, Object> getUsageStatsPayloadData(
            SettingsManager settingsManager,
            String eventName,
            Integer usageStatsAccountId,
            Long settingsFetchTime,
            Long sdkInitTime,
            WingifyInitOptions initOptions
    ) {
        // Get settings and create user ID
        String userId = settingsManager.accountId.toString() + "_" + settingsManager.sdkKey;
        EventArchPayload properties = getEventBasePayload(settingsManager, userId, FunctionUtil.generateSessionId(), eventName, null, null, usageStatsAccountId);
        // Set the required fields as specified
        properties.getD().getEvent().getProps().setProduct(Constants.FME);
        properties.getD().getEvent().getProps().setWingifyMeta(UsageStatsUtil.getInstance().getUsageStats());

        Map<String, Object> data = new HashMap<>();
        data.put("settingsFetchTime", settingsFetchTime);
        data.put("sdkInitTime", sdkInitTime);
        data.put("initConfig", buildInitConfig(initOptions));
        properties.getD().getEvent().getProps().setData(data);

        // Convert to Map and return
        Map<String, Object> payload = WingifyClient.objectMapper.convertValue(properties, Map.class);
        return removeNullValues(payload);
    }

    /**
     * Builds a JSON-serializable map of SDK init options for observability (initConfig).
     * Excludes non-serializable runtime dependencies (callbacks, connectors, builders)
     * because Jackson cannot safely serialize those the way Node's JSON.stringify can.
     *
     * @param options The SDK initialization options to convert into initConfig
     * @return A plain map of serializable init option values, or null if options is null
     */
    private static Map<String, Object> buildInitConfig(WingifyInitOptions options) {
        if (options == null) {
            return null;
        }

        Map<String, Object> initConfig = new HashMap<>();

        // Include plain/serializable config fields as-is
        initConfig.put("sdkKey", options.getSdkKey());
        initConfig.put("accountId", options.getAccountId());
        initConfig.put("logger", options.getLogger());
        initConfig.put("pollInterval", options.getPollInterval());
        initConfig.put("gatewayService", options.getGatewayService());
        initConfig.put("isUsageStatsDisabled", options.getIsUsageStatsDisabled());
        initConfig.put("isBatchingDisabled", options.getIsBatchingDisabled());
        initConfig.put("_wingify_meta", options.getWingifyMetaData());
        initConfig.put("isAliasingEnabled", options.getIsAliasingEnabled());
        initConfig.put("isViaVWO", options.getIsViaVWO());
        initConfig.put("threadPoolConfig", options.getThreadPoolConfig());
        initConfig.put("proxyUrl", options.getProxyUrl());

        // Runtime dependencies are not JSON-safe; record presence only
        initConfig.put("integrations", options.getIntegrations() != null);
        initConfig.put("networkClientInterface", options.getNetworkClientInterface() != null);
        initConfig.put("segmentEvaluator", options.getSegmentEvaluator() != null);
        initConfig.put("storage", options.getStorage() != null);

        // Flatten retry config into a plain map
        if (options.getRetryConfig() != null) {
            Map<String, Object> retryConfig = new HashMap<>();
            retryConfig.put("shouldRetry", options.getRetryConfig().getShouldRetry());
            retryConfig.put("maxRetries", options.getRetryConfig().getMaxRetries());
            retryConfig.put("initialDelay", options.getRetryConfig().getInitialDelay());
            retryConfig.put("backoffMultiplier", options.getRetryConfig().getBackoffMultiplier());
            initConfig.put("retryConfig", retryConfig);
        }

        // Flatten batch event config; flush callback is presence-only
        BatchEventData batchEventData = options.getBatchEventData();
        if (batchEventData != null) {
            Map<String, Object> batchConfig = new HashMap<>();
            batchConfig.put("eventsPerRequest", batchEventData.getEventsPerRequest());
            batchConfig.put("requestTimeInterval", batchEventData.getRequestTimeInterval());
            batchConfig.put("flushCallback", batchEventData.getFlushCallback() != null);
            initConfig.put("batchEventData", batchConfig);
        }

        return initConfig;
    }
}