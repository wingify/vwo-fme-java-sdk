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

import com.wingify.models.Settings;
import java.util.List;
import java.util.Map;

/**
 * Utility class for checking if feature flags or events belong to retired flags.
 * Used to suppress FEATURE_NOT_FOUND and EVENT_NOT_FOUND errors for intentionally retired flags.
 */
public class RetiredFlagUtil {

    /**
     * Checks if a feature flag key is in the retired flags map.
     * Used to suppress FEATURE_NOT_FOUND errors for intentionally retired flags.
     *
     * @param featureKey the feature flag key to check
     * @param settings the settings model containing retired flags configuration
     * @return {@code true} if the flag is retired, {@code false} otherwise
     */
    public static boolean isFeatureFlagRetired(final String featureKey, final Settings settings) {
        // Reject non-string keys early
        if (!DataTypeUtil.isString(featureKey)) {
            return false;
        }

        // Settings must be present to look up retired flags
        if (DataTypeUtil.isNull(settings)) {
            return false;
        }

        // Get retired flag mapping from settings (getter returns empty map when unset)
        final Map<String, List<String>> retiredFlagKeysMapping = settings.getRetiredFlagKeys();

        // Absent or invalid mapping means nothing is retired
        if (!DataTypeUtil.isObject(retiredFlagKeysMapping)) {
            return false;
        }

        // Presence of the key on the map marks the flag as intentionally retired
        final boolean hasRetiredFlagKey = retiredFlagKeysMapping.containsKey(featureKey);
        return hasRetiredFlagKey;
    }

    /**
     * Checks if an event name belongs to any retired feature flag.
     * Used to suppress EVENT_NOT_FOUND errors for events from retired flags.
     *
     * @param eventName the event name to check
     * @param settings the settings model containing retired flags configuration
     * @return {@code true} if the event belongs to a retired flag, {@code false} otherwise
     */
    public static boolean isEventFromRetiredFlag(final String eventName, final Settings settings) {
        // Reject non-string event names early
        if (!DataTypeUtil.isString(eventName)) {
            return false;
        }

        // Settings must be present to look up retired events
        if (DataTypeUtil.isNull(settings)) {
            return false;
        }

        // Flattened list of all events attached to retired flags
        final List<String> retiredEventNames = settings.getRetiredEventNames();

        // Match against events collected from valid event arrays on the mapping
        final boolean isRetiredEvent = retiredEventNames.contains(eventName);
        return isRetiredEvent;
    }
}
