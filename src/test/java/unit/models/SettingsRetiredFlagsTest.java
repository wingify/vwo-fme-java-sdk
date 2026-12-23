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
package unit.models;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wingify.models.Settings;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Validates parsing of settings.retiredFlagKeys into:
 * - getRetiredFlagKeys(): raw mapping
 * - getRetiredFlagKeyNames(): flat list of retired flag keys
 * - getRetiredEventNames(): flat list of all events from retired flags
 */
public class SettingsRetiredFlagsTest {

    /**
     * Creates default retired flag keys fixture for testing.
     *
     * @return map of retired flag key to event names
     */
    private Map<String, List<String>> getDefaultRetiredFlagKeys() {
        Map<String, List<String>> retiredFlagKeys = new LinkedHashMap<>();

        retiredFlagKeys.put("flagR1", Arrays.asList("retiredEvent1", "retiredEvent2"));
        retiredFlagKeys.put("flagR2", Arrays.asList("retiredEvent2", "retiredEvent3"));
        retiredFlagKeys.put("flagR3", new ArrayList<>());

        return retiredFlagKeys;
    }

    @Test
    public void testReturnsEmptyValuesWhenRetiredFlagKeysIsOmitted() {
        Settings settings = new Settings();
        settings.setAccountId(123);
        settings.setVersion(1);

        assertTrue(settings.getRetiredFlagKeys().isEmpty());
        assertTrue(settings.getRetiredFlagKeyNames().isEmpty());
        assertTrue(settings.getRetiredEventNames().isEmpty());
    }

    @Test
    public void testReturnsEmptyValuesWhenRetiredFlagKeysIsEmptyObject() {
        Settings settings = new Settings();
        settings.setAccountId(123);
        settings.setVersion(1);
        settings.setRetiredFlagKeys(new HashMap<>());

        assertTrue(settings.getRetiredFlagKeys().isEmpty());
        assertTrue(settings.getRetiredFlagKeyNames().isEmpty());
        assertTrue(settings.getRetiredEventNames().isEmpty());
    }

    @Test
    public void testParsesRetiredFlagKeysAndExposesFlagKeysAndEventNames() {
        Settings settings = new Settings();
        settings.setAccountId(123);
        settings.setVersion(1);
        settings.setRetiredFlagKeys(getDefaultRetiredFlagKeys());

        assertEquals(getDefaultRetiredFlagKeys(), settings.getRetiredFlagKeys());
        assertEquals(Arrays.asList("flagR1", "flagR2", "flagR3"), settings.getRetiredFlagKeyNames());

        List<String> eventNames = settings.getRetiredEventNames();
        assertEquals(
                Arrays.asList("retiredEvent1", "retiredEvent2", "retiredEvent2", "retiredEvent3"),
                eventNames);
    }

    @Test
    public void testSkipsMalformedRetiredFlagKeysEventValuesInsteadOfThrowing() {
        Map<String, List<String>> malformedRetiredFlags = new LinkedHashMap<>();
        malformedRetiredFlags.put("flagR1", Arrays.asList("retiredEvent1"));
        malformedRetiredFlags.put("flagR3", new ArrayList<>());
        malformedRetiredFlags.put("flagR2", null);

        Settings settings = new Settings();
        settings.setAccountId(123);
        settings.setVersion(1);
        settings.setRetiredFlagKeys(malformedRetiredFlags);

        assertEquals(Arrays.asList("flagR1", "flagR3", "flagR2"), settings.getRetiredFlagKeyNames());
        assertEquals(Collections.singletonList("retiredEvent1"), settings.getRetiredEventNames());
    }

    @Test
    public void testDeserializesObjectShapedRetiredFlagKeysFromJson() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        String settingsJson =
                "{ \"accountId\": 1, \"version\": 1, "
                        + "\"retiredFlagKeys\": { \"f1\": [\"e1\", \"e2\"], \"f2\": [\"e2\"] } }";

        Settings settings = objectMapper.readValue(settingsJson, Settings.class);

        assertEquals(Arrays.asList("e1", "e2"), settings.getRetiredFlagKeys().get("f1"));
        assertEquals(Collections.singletonList("e2"), settings.getRetiredFlagKeys().get("f2"));
        assertEquals(Arrays.asList("f1", "f2"), settings.getRetiredFlagKeyNames());
        assertEquals(Arrays.asList("e1", "e2", "e2"), settings.getRetiredEventNames());
    }
}
