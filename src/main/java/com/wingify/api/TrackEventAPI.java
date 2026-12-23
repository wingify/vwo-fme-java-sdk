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
package com.wingify.api;

import com.wingify.enums.ApiEnum;
import com.wingify.models.user.WingifyUserContext;
import com.wingify.packages.logger.enums.LogLevelEnum;
import com.wingify.ServiceContainer;
import com.wingify.utils.FunctionUtil;
import com.wingify.utils.NetworkUtil;
import com.wingify.utils.RetiredFlagUtil;
import com.wingify.models.request.EventArchPayload;

import java.util.HashMap;
import java.util.Map;

import static com.wingify.utils.ImpressionUtil.encodeURIComponent;

public class TrackEventAPI {

    /**
     * This method is used to track an event for the user.
     * @param eventName The name of the event to track.
     * @param context The user context model containing user-specific data.
     * @param eventProperties event properties for the event
     * @param serviceContainer The service container instance.
     * @return Boolean indicating if the event was successfully tracked.
     */
    public static Boolean track(String eventName, WingifyUserContext context, Map<String, ?> eventProperties, ServiceContainer serviceContainer) {
        serviceContainer.getDebuggerService().addStandardDebugProp("an", ApiEnum.TRACK_EVENT.getValue());
        try {
            if (FunctionUtil.doesEventBelongToAnyFeature(eventName, serviceContainer.getSettings()) || FunctionUtil.doesEventBelongToAnyHoldout(eventName, serviceContainer.getSettings())) {
                createAndSendImpressionForTrack(eventName, context, eventProperties, serviceContainer);
                Map<String, Object> objectToReturn = new HashMap<>();
                objectToReturn.put("eventName", eventName);
                objectToReturn.put("api", ApiEnum.TRACK_EVENT.getValue());
                serviceContainer.getHooksManager().set(objectToReturn);
                serviceContainer.getHooksManager().execute(serviceContainer.getHooksManager().get());
                return true;
            } else {
                // Check if this event belongs to a retired feature flag
                final boolean isRetiredEvent = RetiredFlagUtil.isEventFromRetiredFlag(
                    eventName, 
                    serviceContainer.getSettings()
                );

                // check whether to send error to dacdn
                // Case 1: Events from retired flags: suppress sending to dacdn (local log only)
                // Case 2: Events never linked to any flag: send to dacdn (potential code issue)
                final boolean shouldSendToDacdn = !isRetiredEvent;

                // always log an error if the event does not exist
                serviceContainer.getLoggerService().log(
                    LogLevelEnum.ERROR, 
                    "EVENT_NOT_FOUND", 
                    new HashMap<String, Object>() {
                        {
                            put("eventName", eventName);
                            putAll(serviceContainer.getDebuggerService().getStandardDebugProps());
                        }
                    },
                    shouldSendToDacdn
                );
                return false;
            }
        } catch (Exception e) {
            serviceContainer.getLoggerService().log(LogLevelEnum.ERROR, "EXECUTION_FAILED", new HashMap<String, Object>() {
                {
                    put("err", e.getMessage());
                    putAll(serviceContainer.getDebuggerService().getStandardDebugProps());
                }
            });
            return false;
        }
    }

    /**
     * Creates and sends an impression for a track event.
     * This function constructs the necessary properties and payload for the event
     * and uses the NetworkUtil to send a POST API request.
     * @param eventName  The name of the event to track.
     * @param context    The user context model containing user-specific data.
     * @param eventProperties event properties for the event
     * @param serviceContainer The service container instance.
     * @return void
     */
    private static void createAndSendImpressionForTrack(
            String eventName,
            WingifyUserContext context,
            Map<String, ?> eventProperties,
            ServiceContainer serviceContainer
    ) {
        // Get base properties for the event
        Map<String, String> properties = NetworkUtil.getEventsBaseProperties(
                serviceContainer.getSettingsManager(),
                eventName,
                encodeURIComponent(context.getUserAgent()),
                context.getIpAddress()
        );

        // Construct payload data for tracking the user
        EventArchPayload payload = NetworkUtil.getTrackGoalPayloadData(
                serviceContainer,
                eventName,
                context,
                eventProperties
        );

        // Check if batch event queue is available
        if (serviceContainer.getBatchEventQueue() != null) {
            // Enqueue the event to the batch queue for future processing
            serviceContainer.getBatchEventQueue().enqueue(payload);
        } else {
            // Send the event immediately if batch event queue is not available
            NetworkUtil.sendPostApiRequest(serviceContainer, properties, payload, context, null);
        }
    }
}