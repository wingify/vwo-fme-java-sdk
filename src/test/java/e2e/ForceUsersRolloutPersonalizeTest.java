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
package e2e;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.vwo.VWO;
import com.vwo.models.user.VWOContext;
import com.vwo.models.user.VWOInitOptions;
import com.wingify.WingifyBuilder;
import com.wingify.models.user.GetFlag;
import com.wingify.packages.storage.Storage;
import data.DummySettingsReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.anyBoolean;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

/**
 * Force users ({@code whitelistedSegments}) on Rollout / Personalize.
 *
 * <p>Mirrors Android / proxy QA matrix (Runs A–F):
 * <ul>
 *   <li>A — Rollout force On @ 0% traffic</li>
 *   <li>B — Rollout force + Personalize force (gate passes, then personalize)</li>
 *   <li>C — Personalize force alone under 0% Rollout (R5: gate fails)</li>
 *   <li>D — Multi-rollout priority: force only on 2nd rollout</li>
 *   <li>E — Force disabled ({@code isForcedVariationEnabled=false}) ignores list</li>
 *   <li>F — Control / non-forced user unchanged</li>
 *   <li>G — Rollout Force Off hard exclude</li>
 *   <li>H — Forced OUT as a bare root {@code not}, both lists, and multiple Forced OUT lists</li>
 *   <li>I — Personalize ignores a {@code not} list instead of inverting it</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class ForceUsersRolloutPersonalizeTest {

    private static final String SDK_KEY = "abcd";
    // Must match fixture accountId so UUID hashes in whitelistedSegments align
    private static final int ACCOUNT_ID = 123456;

    private static final String FORCED_USER = "qa_forced";
    private static final String FORCED_USER_2 = "qa_forced_2";
    private static final String CONTROL_USER = "other_user";
    private static final String FORCED_OFF_USER = "qa_forced_off";
    private static final String QA_FORCED_HASH = "2379B0C13B8F50D6ADCCD1CE321D4D67";
    private static final String QA_FORCED_2_HASH = "301D9C959DBA5E099192FA96A6B8D7F1";
    private static final String QA_FORCED_OFF_HASH = "E89A55A422685BFCA432891E91352D7E";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<String, String> settingsMap = new DummySettingsReader().settingsMap;

    @BeforeEach
    public void setup() {
        // Clear storage so prior tests cannot short-circuit evaluation
        Storage.getInstance().attachConnector(null);
    }

    // -------------------------------------------------------------------------
    // Run A — Rollout force On @ 0%
    // -------------------------------------------------------------------------

    @Test
    public void a1_rolloutForcedUserGetsOnAtZeroPercentTraffic() {
        VWO vwo = initVWOWithSettings("ROLLOUT_FORCE_USERS_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER));

        assertNotNull(flag);
        assertTrue(flag.isEnabled(), "Forced user must be enabled at 0% traffic");
        assertEquals(42L, asLong(flag.getVariable("int", 0)));
        assertEquals("forced_rollout", flag.getVariable("string", ""));
    }

    @Test
    public void a2_rolloutCommaStringSecondUserIsAlsoForced() {
        VWO vwo = initVWOWithSettings("ROLLOUT_FORCE_USERS_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER_2));

        assertNotNull(flag);
        assertTrue(flag.isEnabled());
        assertEquals("forced_rollout", flag.getVariable("string", ""));
    }

    // -------------------------------------------------------------------------
    // Run B — Rollout + Personalize both forced
    // -------------------------------------------------------------------------

    @Test
    public void b1_rolloutAndPersonalizeBothForcedReturnsPersonalizeVariables() {
        VWO vwo = initVWOWithSettings("ROLLOUT_AND_PERSONALIZE_FORCE_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER));

        assertNotNull(flag);
        assertTrue(flag.isEnabled(), "Gate must pass via forced rollout");
        assertEquals(
                "personalize_forced",
                flag.getVariable("string", ""),
                "Personalize force should win variables after gate");
    }

    @Test
    public void b2_personalizeOnlyFeatureForcedWithoutAudienceMatch() {
        VWO vwo = initVWOWithSettings("PERSONALIZE_FORCE_USERS_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER));

        assertNotNull(flag);
        assertTrue(flag.isEnabled());
        assertEquals(77L, asLong(flag.getVariable("int", 0)));
        assertEquals("forced_personalize", flag.getVariable("string", ""));
    }

    // -------------------------------------------------------------------------
    // Run C — R5: Personalize force does not bypass failed rollout gate
    // -------------------------------------------------------------------------

    @Test
    public void c1_personalizeForceAloneUnderZeroPercentRolloutLeavesFlagDisabled() {
        VWO vwo = initVWOWithSettings("ROLLOUT_0_PERSONALIZE_FORCE_ONLY_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER));

        assertNotNull(flag);
        assertFalse(
                flag.isEnabled(),
                "Personalize force must NOT bypass failed Rollout gate");
    }

    // -------------------------------------------------------------------------
    // Run D — Multi-rollout priority
    // -------------------------------------------------------------------------

    @Test
    public void d1_firstRolloutMissesThenSecondForcedRolloutWins() {
        VWO vwo = initVWOWithSettings("MULTI_ROLLOUT_FORCE_SECOND_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER));

        assertNotNull(flag);
        assertTrue(flag.isEnabled());
        assertEquals("second_rollout_forced", flag.getVariable("string", ""));
    }

    // -------------------------------------------------------------------------
    // Run E — Force master switch off
    // -------------------------------------------------------------------------

    @Test
    public void e1_isForcedVariationEnabledFalseIgnoresWhitelistedSegments() {
        VWO vwo = initVWOWithSettings("ROLLOUT_FORCE_DISABLED_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER));

        assertNotNull(flag);
        assertFalse(
                flag.isEnabled(),
                "User in whitelistedSegments must be ignored when force toggle is off");
    }

    // -------------------------------------------------------------------------
    // Run F — Control user
    // -------------------------------------------------------------------------

    @Test
    public void f1_controlUserNotForcedOnRolloutAtZeroPercent() {
        VWO vwo = initVWOWithSettings("ROLLOUT_FORCE_USERS_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(CONTROL_USER));

        assertNotNull(flag);
        assertFalse(flag.isEnabled());
    }

    @Test
    public void f2_controlUserNotForcedOnPersonalizeWithoutAudience() {
        VWO vwo = initVWOWithSettings("PERSONALIZE_FORCE_USERS_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(CONTROL_USER));

        assertNotNull(flag);
        assertFalse(flag.isEnabled());
    }

    @Test
    public void f3_controlUserNotForcedWhenRolloutAndPersonalizeListsExist() {
        VWO vwo = initVWOWithSettings("ROLLOUT_AND_PERSONALIZE_FORCE_SETTINGS");
        GetFlag flag = vwo.getFlag("feature1", user(CONTROL_USER));

        assertNotNull(flag);
        assertFalse(flag.isEnabled());
    }

    // -------------------------------------------------------------------------
    // Run G — Rollout Force Off hard exclude (dashboard: "Users who don't get this experience")
    // Personalize has Force On only — no Off / not list.
    // -------------------------------------------------------------------------

    @Test
    public void g1_rolloutForceOffUserExcludedEvenAtHundredPercentTraffic() {
        VWO vwo = initVWOWithSettings("ROLLOUT_FORCE_OFF_HARD_EXCLUDE_SETTINGS");
        // qa_forced is on the Rollout NOT / Force Off list; must not get rollout despite 100% traffic
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER));

        assertNotNull(flag);
        assertFalse(
                flag.isEnabled(),
                "Rollout Force Off user must be hard-excluded (no audience/traffic fallback)");
    }

    @Test
    public void g2_rolloutForceOnUserStillGetsRolloutWhenSiblingIsForceOff() {
        VWO vwo = initVWOWithSettings("ROLLOUT_FORCE_OFF_HARD_EXCLUDE_SETTINGS");
        // qa_forced_2 is on the Rollout Force On list
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER_2));

        assertNotNull(flag);
        assertTrue(flag.isEnabled());
        assertEquals("forced_rollout", flag.getVariable("string", ""));
    }

    @Test
    public void g3_forceOffOnlyDoesNotPassOtherUsersWhoFailSegmentation() throws Exception {
        VWO vwo = initVWOWithSettingsJson(rolloutForceOffOnlySettings());
        GetFlag flag = vwo.getFlag("feature1", user(CONTROL_USER, "country", "IN"));

        assertNotNull(flag);
        assertFalse(flag.isEnabled());
    }

    @Test
    public void g4_forceOffOnlyStillAppliesSegmentationForOtherUsers() throws Exception {
        VWO vwo = initVWOWithSettingsJson(rolloutForceOffOnlySettings());
        GetFlag flag = vwo.getFlag("feature1", user(CONTROL_USER, "country", "US"));

        assertNotNull(flag);
        assertTrue(flag.isEnabled());
        assertEquals("forced_rollout", flag.getVariable("string", ""));
    }

    @Test
    public void g5_forceOffUserStaysExcludedWhenOnlyForceOffListExists() throws Exception {
        VWO vwo = initVWOWithSettingsJson(rolloutForceOffOnlySettings());
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER, "country", "US"));

        assertNotNull(flag);
        assertFalse(flag.isEnabled());
    }

    // -------------------------------------------------------------------------
    // Run H — Forced OUT as a bare root "not", both lists, and multiple Forced OUT lists
    // -------------------------------------------------------------------------

    @Test
    public void h1_rootNotForceOffOnlyExcludesListedUser() throws Exception {
        VWO vwo = initVWOWithSettingsJson(rolloutWithForceList("{\"not\":" + orUsers(QA_FORCED_HASH) + "}"));
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER, "country", "US"));

        assertFalse(flag.isEnabled());
    }

    @Test
    public void h2_rootNotForceOffOnlySendsOtherUsersToSegmentation() throws Exception {
        String settings = rolloutWithForceList("{\"not\":" + orUsers(QA_FORCED_HASH) + "}");
        GetFlag failing = initVWOWithSettingsJson(settings).getFlag("feature1", user(CONTROL_USER, "country", "IN"));
        GetFlag passing = initVWOWithSettingsJson(settings).getFlag("feature1", user(CONTROL_USER, "country", "US"));

        assertFalse(failing.isEnabled());
        assertTrue(passing.isEnabled());
    }

    @Test
    public void h3_userOnBothListsIsExcluded() throws Exception {
        VWO vwo = initVWOWithSettingsJson(rolloutWithForceList(
                "{\"and\":[{\"not\":" + orUsers(QA_FORCED_HASH) + "}," + orUsers(QA_FORCED_HASH) + "]}"));
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER, "country", "US"));

        assertFalse(flag.isEnabled());
    }

    @Test
    public void h4_forceOnUserSkipsFailingSegmentationWhenBothListsExist() throws Exception {
        VWO vwo = initVWOWithSettingsJson(rolloutWithForceList(
                "{\"and\":[{\"not\":" + orUsers(QA_FORCED_HASH) + "}," + orUsers(QA_FORCED_2_HASH) + "]}"));
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER_2, "country", "IN"));

        assertTrue(flag.isEnabled());
        assertEquals("forced_rollout", flag.getVariable("string", ""));
    }

    @Test
    public void h5_otherUserFailingSegmentationIsNotForcedWhenBothListsExist() throws Exception {
        VWO vwo = initVWOWithSettingsJson(rolloutWithForceList(
                "{\"and\":[{\"not\":" + orUsers(QA_FORCED_HASH) + "}," + orUsers(QA_FORCED_2_HASH) + "]}"));
        GetFlag flag = vwo.getFlag("feature1", user(CONTROL_USER, "country", "IN"));

        assertFalse(flag.isEnabled());
    }

    @Test
    public void h6_userOnSecondForceOffListIsExcluded() throws Exception {
        VWO vwo = initVWOWithSettingsJson(rolloutWithForceList(
                "{\"and\":[{\"not\":" + orUsers(QA_FORCED_HASH) + "}," + orUsers(QA_FORCED_2_HASH)
                        + ",{\"not\":" + orUsers(QA_FORCED_OFF_HASH) + "}]}"));
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_OFF_USER, "country", "US"));

        assertFalse(flag.isEnabled());
    }

    @Test
    public void h7_forceOnUserStillForcedBesideTwoForceOffLists() throws Exception {
        VWO vwo = initVWOWithSettingsJson(rolloutWithForceList(
                "{\"and\":[{\"not\":" + orUsers(QA_FORCED_HASH) + "}," + orUsers(QA_FORCED_2_HASH)
                        + ",{\"not\":" + orUsers(QA_FORCED_OFF_HASH) + "}]}"));
        GetFlag flag = vwo.getFlag("feature1", user(FORCED_USER_2, "country", "IN"));

        assertTrue(flag.isEnabled());
    }

    // -------------------------------------------------------------------------
    // Run I — Personalize ignores a "not" list instead of inverting it
    // -------------------------------------------------------------------------

    @Test
    public void i1_personalizeNotOnlyDoesNotForceOtherUsers() throws Exception {
        VWO vwo = initVWOWithSettingsJson(personalizeWithForceList("{\"not\":" + orUsers(QA_FORCED_HASH) + "}"));
        GetFlag flag = vwo.getFlag("feature1", user(CONTROL_USER));

        assertFalse(flag.isEnabled());
    }

    @Test
    public void i2_personalizeNotOnlyStillAppliesSegmentation() throws Exception {
        VWO vwo = initVWOWithSettingsJson(personalizeWithForceList("{\"not\":" + orUsers(QA_FORCED_HASH) + "}"));
        GetFlag flag = vwo.getFlag("feature1", user(CONTROL_USER, "price", "999"));

        assertTrue(flag.isEnabled());
    }

    @Test
    public void i3_personalizeForceOnStillWorksBesideNot() throws Exception {
        String settings = personalizeWithForceList(
                "{\"and\":[{\"not\":" + orUsers(QA_FORCED_HASH) + "}," + orUsers(QA_FORCED_2_HASH) + "]}");
        GetFlag forced = initVWOWithSettingsJson(settings).getFlag("feature1", user(FORCED_USER_2));
        GetFlag other = initVWOWithSettingsJson(settings).getFlag("feature1", user(CONTROL_USER));

        assertTrue(forced.isEnabled());
        assertEquals("forced_personalize", forced.getVariable("string", ""));
        assertFalse(other.isEnabled());
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private VWOContext user(String id) {
        VWOContext context = new VWOContext();
        context.setId(id);
        return context;
    }

    private VWOContext user(String id, String customVariableKey, Object customVariableValue) {
        VWOContext context = user(id);
        Map<String, Object> customVariables = new HashMap<>();
        customVariables.put(customVariableKey, customVariableValue);
        context.setCustomVariables(customVariables);
        return context;
    }

    private String orUsers(String... hashes) {
        return "{\"or\":[{\"user\":\"" + String.join(",", hashes) + "\"}]}";
    }

    /**
     * Rollout at 100% traffic with a country=US audience and the given whitelistedSegments.
     */
    private String rolloutWithForceList(String whitelistedSegments) throws Exception {
        ObjectNode settings = (ObjectNode) MAPPER.readTree(settingsMap.get("ROLLOUT_FORCE_OFF_HARD_EXCLUDE_SETTINGS"));
        ObjectNode campaign = (ObjectNode) settings.get("campaigns").get(0);
        campaign.put("percentTraffic", 100);
        ObjectNode variation = (ObjectNode) campaign.get("variations").get(0);
        variation.set("segments", MAPPER.readTree("{\"or\":[{\"custom_variable\":{\"country\":\"US\"}}]}"));
        variation.set("whitelistedSegments", MAPPER.readTree(whitelistedSegments));
        return MAPPER.writeValueAsString(settings);
    }

    /**
     * Personalize-only feature (audience price=999) with the given whitelistedSegments.
     */
    private String personalizeWithForceList(String whitelistedSegments) throws Exception {
        ObjectNode settings = (ObjectNode) MAPPER.readTree(settingsMap.get("PERSONALIZE_FORCE_USERS_SETTINGS"));
        ObjectNode variation = (ObjectNode) settings.get("campaigns").get(0).get("variations").get(0);
        variation.set("whitelistedSegments", MAPPER.readTree(whitelistedSegments));
        return MAPPER.writeValueAsString(settings);
    }

    /**
     * Rollout whose whitelist contains only Forced OUT, plus a real audience segment.
     */
    private String rolloutForceOffOnlySettings() throws Exception {
        return rolloutWithForceList("{\"and\":[{\"not\":" + orUsers(QA_FORCED_HASH) + "}]}");
    }

    private long asLong(Object value) {
        return ((Number) value).longValue();
    }

    private VWO initVWOWithSettings(String settingsKey) {
        String settingsJson = settingsMap.get(settingsKey);
        assertNotNull(settingsJson, "Missing settings fixture: " + settingsKey);
        return initVWOWithSettingsJson(settingsJson);
    }

    private VWO initVWOWithSettingsJson(String settingsJson) {
        // Clear storage so each init evaluates fresh
        Storage.getInstance().attachConnector(null);

        VWOInitOptions vwoInitOptions = new VWOInitOptions();
        vwoInitOptions.setSdkKey(SDK_KEY);
        vwoInitOptions.setAccountId(ACCOUNT_ID);
        vwoInitOptions.setLogger(new HashMap<>());

        WingifyBuilder wingifyBuilder = new WingifyBuilder(vwoInitOptions);
        WingifyBuilder wingifyBuilderSpy = spy(wingifyBuilder);
        doReturn(settingsJson).when(wingifyBuilderSpy).getSettings(anyBoolean());
        vwoInitOptions.setVwoBuilder(wingifyBuilderSpy);

        return VWO.init(vwoInitOptions);
    }
}
