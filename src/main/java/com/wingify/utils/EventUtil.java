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

import com.wingify.services.SettingsManager;
import com.wingify.enums.EventEnum;
import com.wingify.models.user.WingifyInitOptions;

import java.util.Map;

/**
 * Utility class for handling SDK events
 */
public class EventUtil {

    /**
     * Sends SDK initialization event
     * This event is triggered when the init function is called.
     *
     * @param settingsManager The settings manager containing configuration
     * @param eventName The name of the event to send
     */
    public static void sendSdkInitEvent(SettingsManager settingsManager, String eventName) {
        Map<String, String> properties = NetworkUtil.getEventsBaseProperties(
            settingsManager,
            eventName,
            null,
            null
        );

        Map<String, Object> payload = NetworkUtil.getSdkInitEventPayload(
            settingsManager,
            eventName
        );

        NetworkUtil.sendEventDirectlyToDacdn(settingsManager, properties, payload, eventName);
    }

    /**
     * Sends usage stats event
     * This event is triggered when the usage stats is called.
     *
     * @param settingsManager The settings manager containing configuration
     * @param usageStatsAccountId The account ID of the usage stats account
     * @param settingsFetchTime Time taken to fetch settings in milliseconds (can be null)
     * @param sdkInitTime Time taken to initialize the SDK in milliseconds (can be null)
     * @param initOptions SDK initialization options included as initConfig for observability
     */
    public static void sendUsageStatsEvent(
            SettingsManager settingsManager,
            Integer usageStatsAccountId,
            Long settingsFetchTime,
            Long sdkInitTime,
            WingifyInitOptions initOptions
    ) {
        Map<String, String> properties = NetworkUtil.getEventsBaseProperties(
            settingsManager,
            EventEnum.WINGIFY_USAGE_STATS.getValue(),
            null,
            null,
            usageStatsAccountId
        );

        Map<String, Object> payload = NetworkUtil.getUsageStatsPayloadData(
            settingsManager,
            EventEnum.WINGIFY_USAGE_STATS.getValue(),
            usageStatsAccountId,
            settingsFetchTime,
            sdkInitTime,
            initOptions
        );

        // Send the event immediately
        NetworkUtil.sendEventDirectlyToDacdn(settingsManager, properties, payload, EventEnum.WINGIFY_USAGE_STATS.getValue());
    }
} 