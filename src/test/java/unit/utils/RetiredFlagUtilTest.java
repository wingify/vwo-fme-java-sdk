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
package unit.utils;

import com.wingify.models.Settings;
import com.wingify.utils.RetiredFlagUtil;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for RetiredFlagUtil helpers used by getFlag / trackEvent
 * to decide whether FEATURE_NOT_FOUND / EVENT_NOT_FOUND should be sent to DaCDN.
 */
public class RetiredFlagUtilTest {

    /**
     * Builds a Settings object with the given retiredFlagKeys payload.
     *
     * @param retiredFlagKeys retired flags map, empty map, or null to omit the field
     * @return Settings object for testing
     */
    private Settings createSettingsWithRetiredFlags(final Map<String, List<String>> retiredFlagKeys) {
        Settings settings = new Settings();
        settings.setAccountId(123);
        settings.setVersion(1);

        if (retiredFlagKeys != null) {
            settings.setRetiredFlagKeys(retiredFlagKeys);
        }

        return settings;
    }

    /**
     * Default retired flags fixture.
     *
     * @return map of retired flag key to event names for testing
     */
    private Map<String, List<String>> getDefaultRetiredFlagKeys() {
        Map<String, List<String>> retiredFlagKeys = new LinkedHashMap<>();

        retiredFlagKeys.put("flagR1", Arrays.asList("retiredEvent1", "retiredEvent2"));
        retiredFlagKeys.put("flagR2", Arrays.asList("retiredEvent2", "retiredEvent3"));
        retiredFlagKeys.put("flagR3", new ArrayList<>());

        return retiredFlagKeys;
    }

    @Test
    public void testIsFeatureFlagRetired_ReturnsTrueWhenFlagIsRetired() {
        Settings settings = createSettingsWithRetiredFlags(getDefaultRetiredFlagKeys());

        assertTrue(RetiredFlagUtil.isFeatureFlagRetired("flagR1", settings));
        assertTrue(RetiredFlagUtil.isFeatureFlagRetired("flagR2", settings));
        assertTrue(RetiredFlagUtil.isFeatureFlagRetired("flagR3", settings));
    }

    @Test
    public void testIsFeatureFlagRetired_ReturnsFalseWhenFlagIsNotRetired() {
        Settings settings = createSettingsWithRetiredFlags(getDefaultRetiredFlagKeys());

        assertFalse(RetiredFlagUtil.isFeatureFlagRetired("activeFlag", settings));
        assertFalse(RetiredFlagUtil.isFeatureFlagRetired("unknownFlag", settings));
    }

    @Test
    public void testIsFeatureFlagRetired_ReturnsFalseWhenRetiredFlagKeysIsMissing() {
        Settings settings = createSettingsWithRetiredFlags(null);

        assertFalse(RetiredFlagUtil.isFeatureFlagRetired("flagR1", settings));
    }

    @Test
    public void testIsFeatureFlagRetired_ReturnsFalseWhenRetiredFlagKeysIsEmpty() {
        Settings settings = createSettingsWithRetiredFlags(new HashMap<>());

        assertFalse(RetiredFlagUtil.isFeatureFlagRetired("flagR1", settings));
    }

    @Test
    public void testIsFeatureFlagRetired_ReturnsFalseForInvalidInput() {
        Settings settings = createSettingsWithRetiredFlags(getDefaultRetiredFlagKeys());

        assertFalse(RetiredFlagUtil.isFeatureFlagRetired(null, settings));
        assertFalse(RetiredFlagUtil.isFeatureFlagRetired("flagR1", null));
    }

    @Test
    public void testIsEventFromRetiredFlag_ReturnsTrueForEventInOneRetiredFlag() {
        Settings settings = createSettingsWithRetiredFlags(getDefaultRetiredFlagKeys());

        assertTrue(RetiredFlagUtil.isEventFromRetiredFlag("retiredEvent1", settings));
        assertTrue(RetiredFlagUtil.isEventFromRetiredFlag("retiredEvent3", settings));
    }

    @Test
    public void testIsEventFromRetiredFlag_ReturnsTrueForEventInMultipleRetiredFlags() {
        Settings settings = createSettingsWithRetiredFlags(getDefaultRetiredFlagKeys());

        // retiredEvent2 appears in both flagR1 and flagR2
        assertTrue(RetiredFlagUtil.isEventFromRetiredFlag("retiredEvent2", settings));
    }

    @Test
    public void testIsEventFromRetiredFlag_ReturnsFalseForUnknownEvent() {
        Settings settings = createSettingsWithRetiredFlags(getDefaultRetiredFlagKeys());

        assertFalse(RetiredFlagUtil.isEventFromRetiredFlag("unknownEvent", settings));
        assertFalse(RetiredFlagUtil.isEventFromRetiredFlag("activeEvent", settings));
    }

    @Test
    public void testIsEventFromRetiredFlag_ReturnsFalseWhenRetiredFlagKeysIsMissing() {
        Settings settings = createSettingsWithRetiredFlags(null);

        assertFalse(RetiredFlagUtil.isEventFromRetiredFlag("retiredEvent1", settings));
    }

    @Test
    public void testIsEventFromRetiredFlag_ReturnsFalseWhenRetiredFlagKeysIsEmpty() {
        Settings settings = createSettingsWithRetiredFlags(new HashMap<>());

        assertFalse(RetiredFlagUtil.isEventFromRetiredFlag("retiredEvent1", settings));
    }

    @Test
    public void testIsEventFromRetiredFlag_ReturnsFalseForInvalidInput() {
        Settings settings = createSettingsWithRetiredFlags(getDefaultRetiredFlagKeys());

        assertFalse(RetiredFlagUtil.isEventFromRetiredFlag(null, settings));
        assertFalse(RetiredFlagUtil.isEventFromRetiredFlag("retiredEvent1", null));
    }
}
