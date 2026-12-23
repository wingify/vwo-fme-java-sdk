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
package unit.api;

import com.wingify.ServiceContainer;
import com.wingify.api.GetFlagAPI;
import com.wingify.models.Feature;
import com.wingify.models.Holdout;
import com.wingify.models.Settings;
import com.wingify.models.request.EventArchPayload;
import com.wingify.models.user.GetFlag;
import com.wingify.models.user.WingifyInitOptions;
import com.wingify.models.user.WingifyUserContext;
import com.wingify.packages.logger.enums.LogLevelEnum;
import com.wingify.packages.storage.Connector;
import com.wingify.packages.storage.Storage;
import com.wingify.services.BatchEventQueue;
import com.wingify.services.LoggerService;
import com.wingify.services.SettingsManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Matchers.anyMap;
import static org.mockito.Matchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the stored holdout decision path of getFlag.
 *
 * <p>Covers a user already stored as in a holdout, who then meets a newly added holdout with a segment.
 * The new holdout segment has to be evaluated without the segmentation evaluator being primed beforehand.</p>
 */
public class StoredHoldoutDecisionTest {

    private static final String SDK_KEY = "test-sdk-key";
    private static final Integer ACCOUNT_ID = 1234;
    private static final String USER_ID = "user-1";
    private static final Integer FEATURE_ID = 4;
    private static final String FEATURE_KEY = "featureFlag4";
    private static final Integer STORED_HOLDOUT_ID = 9;
    private static final Integer NEW_HOLDOUT_ID = 10;

    private LoggerService loggerService;
    private Connector storageConnector;
    private BatchEventQueue batchEventQueue;

    @BeforeEach
    public void setUp() throws Exception {
        loggerService = spy(new LoggerService(new HashMap<>()));
        batchEventQueue = mock(BatchEventQueue.class);

        // storage already remembers the user as in the first holdout from an earlier call
        Map<String, Object> storedData = new HashMap<>();
        storedData.put("featureKey", FEATURE_KEY);
        storedData.put("userId", USER_ID);
        storedData.put("isInHoldoutId", new ArrayList<>(Collections.singletonList(STORED_HOLDOUT_ID)));
        storageConnector = mock(Connector.class);
        when(storageConnector.get(FEATURE_KEY, USER_ID)).thenReturn(storedData);
        Storage.getInstance().attachConnector(storageConnector);
    }

    @AfterEach
    public void tearDown() {
        // storage is a singleton, so the mock must not leak into other tests
        Storage.getInstance().attachConnector(null);
    }

    /**
     * Checks that a user stored in a holdout who passes the new holdout segment is put in it,
     * the flag stays off, storage gets both holdouts and the new holdout impression is queued.
     */
    @Test
    @DisplayName("Stored holdout user passing a new holdout segment should be added to it")
    public void storedHoldoutUserPassingNewHoldoutSegmentIsAddedToIt() throws Exception {
        ServiceContainer serviceContainer = buildServiceContainer();

        GetFlag flag = GetFlagAPI.getFlag(FEATURE_KEY, buildContext("gold"), serviceContainer);

        // a stored holdout decision always keeps the flag off
        assertFalse(flag.isEnabled());
        verifyNoHoldoutErrorsLogged();

        // the new holdout has full traffic, so passing its segment puts the user in it
        Map<String, Object> savedData = captureSavedStorageData();
        assertEquals(Arrays.asList(STORED_HOLDOUT_ID, NEW_HOLDOUT_ID), savedData.get("isInHoldoutId"));
        assertEquals(Collections.emptyList(), savedData.get("notInHoldoutId"));

        // only the new holdout is evaluated, the stored one is skipped
        EventArchPayload payload = captureQueuedPayload();
        assertEquals(NEW_HOLDOUT_ID, payload.getD().getEvent().getProps().getId());
        assertEquals("1", payload.getD().getEvent().getProps().getVariation());
    }

    /**
     * Checks that a user stored in a holdout who fails the new holdout segment is marked as not in it,
     * the flag stays off and the not in holdout impression is queued.
     */
    @Test
    @DisplayName("Stored holdout user failing a new holdout segment should be marked not in it")
    public void storedHoldoutUserFailingNewHoldoutSegmentIsMarkedNotInIt() throws Exception {
        ServiceContainer serviceContainer = buildServiceContainer();

        GetFlag flag = GetFlagAPI.getFlag(FEATURE_KEY, buildContext("silver"), serviceContainer);

        assertFalse(flag.isEnabled());
        verifyNoHoldoutErrorsLogged();

        // the segment turned the user away, so the new holdout lands in the not in list
        Map<String, Object> savedData = captureSavedStorageData();
        assertEquals(Collections.singletonList(STORED_HOLDOUT_ID), savedData.get("isInHoldoutId"));
        assertEquals(Collections.singletonList(NEW_HOLDOUT_ID), savedData.get("notInHoldoutId"));

        EventArchPayload payload = captureQueuedPayload();
        assertEquals(NEW_HOLDOUT_ID, payload.getD().getEvent().getProps().getId());
        assertEquals("2", payload.getD().getEvent().getProps().getVariation());
    }

    /**
     * Verifies that neither the stored holdout block nor the segmentation manager logged an error.
     */
    private void verifyNoHoldoutErrorsLogged() {
        verify(loggerService, never()).log(eq(LogLevelEnum.ERROR), eq("ERROR_PARSING_HOLDOUT_DATA"), anyMap());
        verify(loggerService, never()).log(eq(LogLevelEnum.ERROR), eq("ERROR_VALIDATING_SEGMENTATION"), anyMap());
    }

    /**
     * Captures the data written to storage during the getFlag call.
     *
     * @return Map of data saved to storage.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> captureSavedStorageData() throws Exception {
        ArgumentCaptor<Map> captor = ArgumentCaptor.forClass(Map.class);
        verify(storageConnector).set(captor.capture());
        return captor.getValue();
    }

    /**
     * Captures the single holdout impression queued during the getFlag call.
     *
     * @return The queued variation shown payload.
     */
    private EventArchPayload captureQueuedPayload() {
        ArgumentCaptor<EventArchPayload> captor = ArgumentCaptor.forClass(EventArchPayload.class);
        verify(batchEventQueue).enqueue(captor.capture());
        return captor.getValue();
    }

    /**
     * Builds a fresh service container, whose segmentation evaluator is not primed, like on a real getFlag call.
     *
     * @return The service container serving the mocked settings.
     */
    private ServiceContainer buildServiceContainer() {
        WingifyInitOptions initOptions = new WingifyInitOptions();
        initOptions.setSdkKey(SDK_KEY);
        initOptions.setAccountId(ACCOUNT_ID);
        return new ServiceContainer(
                USER_ID,
                loggerService,
                new SettingsManager(initOptions, loggerService),
                initOptions,
                batchEventQueue,
                buildSettings());
    }

    /**
     * Builds a user context carrying the given plan as a custom variable.
     *
     * @param plan The plan the new holdout segment is matched against.
     * @return The user context.
     */
    private WingifyUserContext buildContext(String plan) {
        Map<String, Object> customVariables = new HashMap<>();
        customVariables.put("plan", plan);
        WingifyUserContext context = new WingifyUserContext();
        context.setId(USER_ID);
        context.setCustomVariables(customVariables);
        return context;
    }

    /**
     * Builds settings with the feature, the stored holdout and a newly added holdout that only accepts gold plan users.
     *
     * @return The mocked settings.
     */
    private Settings buildSettings() {
        Feature feature = new Feature();
        feature.setId(FEATURE_ID);
        feature.setKey(FEATURE_KEY);
        feature.setName("Feature Flag 4");
        feature.setStatus("ON");
        feature.setIsGatewayServiceRequired(false);
        feature.setRules(new ArrayList<>());

        Map<String, Object> goldPlanSegment = new HashMap<>();
        goldPlanSegment.put("or", Collections.singletonList(
                Collections.singletonMap("custom_variable", Collections.singletonMap("plan", "gold"))));

        Settings settings = new Settings();
        settings.setAccountId(ACCOUNT_ID);
        settings.setSdkKey(SDK_KEY);
        settings.setCampaigns(new ArrayList<>());
        settings.setFeatures(new ArrayList<>(Collections.singletonList(feature)));
        settings.setHoldouts(new ArrayList<>(Arrays.asList(
                buildHoldout(STORED_HOLDOUT_ID, "stored-holdout", new HashMap<>()),
                buildHoldout(NEW_HOLDOUT_ID, "new-holdout", goldPlanSegment))));
        return settings;
    }

    /**
     * Builds a global holdout with full traffic and the given segment.
     *
     * @param id       The holdout id.
     * @param name     The holdout name.
     * @param segments The segment the holdout is evaluated against.
     * @return The holdout.
     */
    private Holdout buildHoldout(Integer id, String name, Map<String, Object> segments) {
        Holdout holdout = new Holdout();
        holdout.setId(id);
        holdout.setName(name);
        holdout.setIsGlobal(true);
        holdout.setPercentTraffic(100);
        holdout.setFeatureIds(Collections.singletonList(FEATURE_ID));
        holdout.setSegments(segments);
        return holdout;
    }
}
