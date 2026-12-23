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

import com.wingify.ServiceContainer;
import com.wingify.api.GetFlagAPI;
import com.wingify.enums.CampaignTypeEnum;
import com.wingify.enums.EventEnum;
import com.wingify.models.Campaign;
import com.wingify.models.Feature;
import com.wingify.models.Holdout;
import com.wingify.models.ImpactCampaign;
import com.wingify.models.Rule;
import com.wingify.models.Settings;
import com.wingify.models.Variation;
import com.wingify.models.request.EventArchPayload;
import com.wingify.models.user.GetFlag;
import com.wingify.models.user.WingifyInitOptions;
import com.wingify.models.user.WingifyUserContext;
import com.wingify.packages.storage.Connector;
import com.wingify.packages.storage.Storage;
import com.wingify.services.BatchEventQueue;
import com.wingify.services.CampaignDecisionService;
import com.wingify.services.LoggerService;
import com.wingify.services.SettingsManager;
import com.wingify.services.StorageService;
import com.wingify.utils.HoldoutUtil;
import com.wingify.utils.NetworkUtil;
import com.wingify.utils.RuleEvaluationUtil;
import com.wingify.utils.SettingsUtil;
import com.wingify.utils.UUIDUtils;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Matchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for custom attributes.
 *
 * <p>Covers the {@code custom_attribute} segmentation operator and the post-segmentation keys
 * it registers, which are then sent as visitor properties on the variation shown event.</p>
 */
public class CustomAttributeTest {

    private static final String SDK_KEY = "test-sdk-key";
    private static final Integer ACCOUNT_ID = 1234;
    private static final Integer CAMPAIGN_ID = 4;
    private static final Integer VARIATION_ID = 1;
    private static final Integer FEATURE_ID = 4;
    private static final Integer HOLDOUT_ID = 9;
    private static final Integer IMPACT_CAMPAIGN_ID = 5;

    private LoggerService loggerService;
    private WingifyInitOptions initOptions;
    private BatchEventQueue batchEventQueue;

    @BeforeEach
    public void setUp() throws Exception {
        loggerService = new LoggerService(new HashMap<>());
        initOptions = new WingifyInitOptions();
        initOptions.setSdkKey(SDK_KEY);
        initOptions.setAccountId(ACCOUNT_ID);
        batchEventQueue = mock(BatchEventQueue.class);

        Connector storageConnector = mock(Connector.class);
        when(storageConnector.get(anyString(), anyString())).thenReturn(new HashMap<String, Object>());
        Storage.getInstance().attachConnector(storageConnector);
    }

    @AfterEach
    public void tearDown() {
        Storage.getInstance().attachConnector(null);
    }

    /**
     * Checks that setCustomAttributes stores the map and getCustomAttributes returns the same values.
     */
    @Test
    @DisplayName("Context should expose the custom attributes it was given")
    public void customAttributesAreAvailableOnContext() {
        WingifyUserContext context = buildContext(null, attributes("plan", "gold", "tier", "enterprise"));

        // the context has to hand back exactly what the caller put in, untouched
        assertEquals("gold", context.getCustomAttributes().get("plan"));
        assertEquals("enterprise", context.getCustomAttributes().get("tier"));
    }

    /**
     * Checks that the custom_attribute operator understands the same value operators as custom_variable,
     * such as lower(), gt() and exact match.
     */
    @Test
    @DisplayName("custom_attribute should support the same operators as custom_variable")
    public void customAttributeOperatorsMatchCustomVariableOperators() {
        WingifyUserContext context = buildContext(null, attributes("plan", "Gold", "age", "21"));
        ServiceContainer serviceContainer = buildServiceContainer(new Settings(), context);

        // lower() compares without casing, so "Gold" still matches "gold"
        assertTrue(validate(serviceContainer, "{\"custom_attribute\":{\"plan\":\"lower(gold)\"}}"));
        // gt() reads the attribute as a number even though it was passed as a string
        assertTrue(validate(serviceContainer, "{\"custom_attribute\":{\"age\":\"gt(18)\"}}"));
        // a plain value needs an exact match, so "Gold" is not "silver"
        assertFalse(validate(serviceContainer, "{\"custom_attribute\":{\"plan\":\"silver\"}}"));
    }

    /**
     * Checks that a custom_variable condition does not match against a key that exists only in custom attributes.
     */
    @Test
    @DisplayName("custom_variable should not read values from custom attributes")
    public void customVariableOperatorDoesNotReadCustomAttributes() {
        WingifyUserContext context = buildContext(null, attributes("plan", "Gold"));
        ServiceContainer serviceContainer = buildServiceContainer(new Settings(), context);

        // the two maps stay separate, so custom_variable finds nothing even though "plan" exists as an attribute
        assertFalse(validate(serviceContainer, "{\"custom_variable\":{\"plan\":\"Gold\"}}"));
    }

    /**
     * Checks that custom_attribute conditions evaluate correctly inside and, or, not and nested combinations,
     * including an or that mixes a custom_attribute with a custom_variable.
     */
    @Test
    @DisplayName("custom_attribute should work inside and, or and not conditions")
    public void customAttributeSupportsAndOrNotConditions() {
        // the user is gold and enterprise as attributes, and 18 as a custom variable
        WingifyUserContext context = buildContext(
                variables("age", "18"),
                attributes("plan", "gold", "tier", "enterprise"));
        ServiceContainer serviceContainer = buildServiceContainer(new Settings(), context);

        // AND: both custom attributes have to match
        assertTrue(validate(serviceContainer,
                "{\"and\":[{\"custom_attribute\":{\"plan\":\"gold\"}},{\"custom_attribute\":{\"tier\":\"enterprise\"}}]}"));
        assertFalse(validate(serviceContainer,
                "{\"and\":[{\"custom_attribute\":{\"plan\":\"gold\"}},{\"custom_attribute\":{\"tier\":\"starter\"}}]}"));

        // OR: either one matching is enough
        assertTrue(validate(serviceContainer,
                "{\"or\":[{\"custom_attribute\":{\"plan\":\"silver\"}},{\"custom_attribute\":{\"tier\":\"enterprise\"}}]}"));
        assertFalse(validate(serviceContainer,
                "{\"or\":[{\"custom_attribute\":{\"plan\":\"silver\"}},{\"custom_attribute\":{\"tier\":\"starter\"}}]}"));

        // a custom variable and a custom attribute can satisfy the same OR condition
        assertTrue(validate(serviceContainer,
                "{\"or\":[{\"custom_attribute\":{\"plan\":\"silver\"}},{\"custom_variable\":{\"age\":\"18\"}}]}",
                variables("age", "18")));

        // NOT: inverts the custom attribute match
        assertTrue(validate(serviceContainer, "{\"not\":{\"custom_attribute\":{\"plan\":\"free\"}}}"));
        assertFalse(validate(serviceContainer, "{\"not\":{\"custom_attribute\":{\"plan\":\"gold\"}}}"));

        // nested and + or + not, the user is gold and is not on the starter tier
        assertTrue(validate(serviceContainer,
                "{\"and\":[{\"or\":[{\"custom_attribute\":{\"plan\":\"gold\"}},{\"custom_attribute\":{\"plan\":\"silver\"}}]},"
                        + "{\"not\":{\"custom_attribute\":{\"tier\":\"starter\"}}}]}"));
    }

    /**
     * Checks that when pre-segmentation passes, the custom attribute keys are registered for post-segmentation
     * next to keys the caller already added, and their values are sent as visitor properties on the variation shown event.
     */
    @Test
    @DisplayName("Passing pre-segment should send custom attributes on the variation shown event")
    public void passingPreSegmentAttachesCustomAttributesToVariationShown() {
        WingifyUserContext context = buildContext(variables("age", "18"), attributes("plan", "gold"));
        // a key registered by the caller has to survive alongside the custom attribute keys
        context.setPostSegmentationVariables(new ArrayList<>(Collections.singletonList("age")));
        ServiceContainer serviceContainer = buildServiceContainer(new Settings(), context);

        // rollout rule that only lets gold plan users in
        Campaign campaign = buildRolloutCampaign(segment("{\"or\":[{\"custom_attribute\":{\"plan\":\"gold\"}}]}"));
        boolean passed = new CampaignDecisionService().getPreSegmentationDecision(campaign, context, serviceContainer);

        assertTrue(passed);
        // the attribute key is registered next to the key the caller had already added
        assertTrue(context.getPostSegmentationVariables().containsAll(Arrays.asList("age", "plan")));

        // registered keys then travel on the event, picking up their values from the context
        Map<String, Object> visitorProps = buildVariationShownVisitorProps(serviceContainer, context);
        assertEquals("gold", visitorProps.get("plan"));
        assertEquals("18", visitorProps.get("age"));
    }

    /**
     * Checks that when pre-segmentation fails, no custom attribute keys are registered for post-segmentation.
     */
    @Test
    @DisplayName("Failing pre-segment should not send custom attributes")
    public void failingPreSegmentDoesNotAttachCustomAttributes() {
        // this user is on silver, so the gold only rule below will turn them away
        WingifyUserContext context = buildContext(null, attributes("plan", "silver"));
        ServiceContainer serviceContainer = buildServiceContainer(new Settings(), context);

        Campaign campaign = buildRolloutCampaign(segment("{\"or\":[{\"custom_attribute\":{\"plan\":\"gold\"}}]}"));
        boolean passed = new CampaignDecisionService().getPreSegmentationDecision(campaign, context, serviceContainer);

        assertFalse(passed);
        // a user who did not qualify must not register anything for the event
        assertTrue(context.getPostSegmentationVariables().isEmpty());
    }

    /**
     * Checks that a campaign with no segment lets the user through and registers every custom attribute key,
     * and nothing else, for post-segmentation.
     */
    @Test
    @DisplayName("Campaign without a segment should send every custom attribute")
    public void emptySegmentAttachesEveryCustomAttribute() {
        WingifyUserContext context = buildContext(null, attributes("plan", "gold", "tier", "enterprise"));
        ServiceContainer serviceContainer = buildServiceContainer(new Settings(), context);

        // a rollout with no segment at all, so segmentation is skipped and everybody qualifies
        Campaign campaign = buildRolloutCampaign(new HashMap<>());
        boolean passed = new CampaignDecisionService().getPreSegmentationDecision(campaign, context, serviceContainer);

        assertTrue(passed);
        // every attribute is registered, and the size check makes sure no extra key sneaks in
        assertTrue(context.getPostSegmentationVariables().containsAll(Arrays.asList("plan", "tier")));
        assertEquals(2, context.getPostSegmentationVariables().size());
    }

    /**
     * Checks that when a key exists in both custom variables and custom attributes, the custom variable value
     * is sent on the variation shown event, while keys present in only one map are sent from that map.
     */
    @Test
    @DisplayName("Custom variable value should win when the same key is a custom attribute too")
    public void customVariableValueWinsWhenKeyExistsInBoth() {
        // "plan" is present in both maps but with different values, which is the clash we care about
        WingifyUserContext context = buildContext(
                variables("plan", "free", "age", "18"),
                attributes("plan", "gold", "tier", "enterprise"));
        context.setPostSegmentationVariables(new ArrayList<>(Arrays.asList("plan", "age", "tier")));
        ServiceContainer serviceContainer = buildServiceContainer(new Settings(), context);

        Map<String, Object> visitorProps = buildVariationShownVisitorProps(serviceContainer, context);

        // the custom variable value is sent for the clashing key
        assertEquals("free", visitorProps.get("plan"));
        // keys that live in only one map are still sent from wherever they exist
        assertEquals("18", visitorProps.get("age"));
        assertEquals("enterprise", visitorProps.get("tier"));
    }

    /**
     * Checks that a user forced onto a variation still sends custom attributes on the variation shown event,
     * even when the campaign audience would have turned them away.
     */
    @Test
    @DisplayName("Forced user should send custom attributes on the variation shown event")
    public void forcedUserSendsCustomAttributesOnVariationShown() {
        WingifyUserContext context = buildContext(null, attributes("plan", "gold", "tier", "enterprise"));
        ServiceContainer serviceContainer = buildServiceContainer(new Settings(), context);
        // audience the forced user does not match, so only the force list can let them in
        Campaign campaign = buildForcedRolloutCampaign(context);

        Map<String, Object> result = RuleEvaluationUtil.evaluateRule(
                serviceContainer,
                buildFeature(),
                campaign,
                context,
                new HashMap<>(),
                new HashMap<>(),
                new StorageService(),
                new HashMap<>());

        EventArchPayload payload = (EventArchPayload) result.get("payload");
        Map<String, Object> visitorProps = payload.getD().getVisitor().getProps();
        assertEquals("gold", visitorProps.get("plan"));
        assertEquals("enterprise", visitorProps.get("tier"));
        assertTrue(context.getPostSegmentationVariables().containsAll(Arrays.asList("plan", "tier")));
    }

    /**
     * Checks that when a holdout segment built on custom_attribute passes, the custom attribute keys
     * are registered for post-segmentation and sent as visitor properties on the holdout event.
     */
    @Test
    @DisplayName("Passing holdout segment should send custom attributes")
    public void passingHoldoutSegmentAttachesCustomAttributes() {
        WingifyUserContext context = buildContext(null, attributes("plan", "gold", "tier", "enterprise"));
        // a global holdout that only accepts gold plan users
        Settings settings = buildSettingsWithHoldout(segment("{\"or\":[{\"custom_attribute\":{\"plan\":\"gold\"}}]}"));
        ServiceContainer serviceContainer = buildServiceContainer(settings, context);

        Map<String, Object> holdoutResult = HoldoutUtil.getMatchedHoldouts(serviceContainer, buildFeature(), context, null);

        // a passing holdout segment still registers the attributes for the in holdout impression
        assertTrue(context.getPostSegmentationVariables().containsAll(Arrays.asList("plan", "tier")));

        // the holdout impression has to carry those values, otherwise reports cannot segment on them
        Map<String, Object> visitorProps = holdoutVisitorProps(holdoutResult);
        assertEquals("gold", visitorProps.get("plan"));
        assertEquals("enterprise", visitorProps.get("tier"));
    }

    /**
     * Checks that when a holdout segment built on custom_attribute fails, the custom attribute keys
     * are still registered and sent on the not in holdout event, because that impression is counted in reports.
     */
    @Test
    @DisplayName("Failing holdout segment should still send custom attributes")
    public void failingHoldoutSegmentStillSendsCustomAttributes() {
        // silver user against a gold only holdout, so the holdout segment turns them away
        WingifyUserContext context = buildContext(null, attributes("plan", "silver", "tier", "enterprise"));
        Settings settings = buildSettingsWithHoldout(segment("{\"or\":[{\"custom_attribute\":{\"plan\":\"gold\"}}]}"));
        ServiceContainer serviceContainer = buildServiceContainer(settings, context);

        Map<String, Object> holdoutResult = HoldoutUtil.getMatchedHoldouts(serviceContainer, buildFeature(), context, null);

        // not in holdout is still reported, so the attributes have to be registered
        assertTrue(context.getPostSegmentationVariables().containsAll(Arrays.asList("plan", "tier")));

        // the not in holdout impression carries the values reports will break the count down by
        Map<String, Object> visitorProps = holdoutVisitorProps(holdoutResult);
        assertEquals("silver", visitorProps.get("plan"));
        assertEquals("enterprise", visitorProps.get("tier"));
    }

    /**
     * Checks that a user who gets the feature still sends custom attributes on the impact event.
     */
    @Test
    @DisplayName("Impact On should send custom attributes")
    public void impactOnSendsCustomAttributes() {
        WingifyUserContext context = buildContext(null, attributes("plan", "gold", "tier", "enterprise"));
        Settings settings = buildSettingsWithImpact(segment("{\"or\":[{\"custom_attribute\":{\"plan\":\"gold\"}}]}"));
        ServiceContainer serviceContainer = buildGetFlagServiceContainer(settings, context);

        GetFlag flag = GetFlagAPI.getFlag("featureFlag4", context, serviceContainer);

        assertTrue(flag.isEnabled());
        Map<String, Object> visitorProps = impactVisitorProps();
        assertEquals("gold", visitorProps.get("plan"));
        assertEquals("enterprise", visitorProps.get("tier"));
    }

    /**
     * Checks that a user who fails targeting still sends custom attributes on the impact event,
     * because impact counts Flag Off users too.
     */
    @Test
    @DisplayName("Impact Off should still send custom attributes")
    public void impactOffStillSendsCustomAttributes() {
        WingifyUserContext context = buildContext(null, attributes("plan", "silver", "tier", "enterprise"));
        Settings settings = buildSettingsWithImpact(segment("{\"or\":[{\"custom_attribute\":{\"plan\":\"gold\"}}]}"));
        ServiceContainer serviceContainer = buildGetFlagServiceContainer(settings, context);

        GetFlag flag = GetFlagAPI.getFlag("featureFlag4", context, serviceContainer);

        assertFalse(flag.isEnabled());
        Map<String, Object> visitorProps = impactVisitorProps();
        assertEquals("silver", visitorProps.get("plan"));
        assertEquals("enterprise", visitorProps.get("tier"));
    }

    /**
     * Checks that a custom_attribute inlist() condition makes processSettings set isGatewayServiceRequired
     * on both the feature and the holdout that use it.
     */
    @Test
    @DisplayName("custom_attribute with inlist should mark settings as needing the gateway service")
    public void customAttributeInlistMarksSettingsForGatewayService() {
        // the dashboard sends list checks as { custom_attribute: { name: "inlist(list-id)" } }
        Map<String, Object> inlistSegment = segment("{\"or\":[{\"custom_attribute\":{\"name\":\"inlist(list-1)\"}}]}");

        // the rule is reached through the feature, so the link from feature to campaign has to exist
        Campaign campaign = buildRolloutCampaign(inlistSegment);
        Feature feature = buildFeature();
        feature.setRules(new ArrayList<>(Collections.singletonList(buildRolloutRule())));

        // processSettings updates the lists in place, so they have to be mutable
        Settings settings = buildSettingsWithHoldout(inlistSegment);
        settings.setCampaigns(new ArrayList<>(Collections.singletonList(campaign)));
        settings.setFeatures(new ArrayList<>(Collections.singletonList(feature)));

        SettingsUtil.processSettings(settings, loggerService);

        // both feature and holdout need the flag, otherwise the list lookup would never be made
        assertTrue(settings.getFeatures().get(0).getIsGatewayServiceRequired());
        assertTrue(settings.getHoldouts().get(0).getIsGatewayServiceRequired());
    }

    /**
     * Builds a user context carrying the given custom variables and custom attributes.
     *
     * @param customVariables  Custom variables for the context, may be null.
     * @param customAttributes Custom attributes for the context, may be null.
     * @return The user context to run the assertions against.
     */
    private WingifyUserContext buildContext(Map<String, Object> customVariables, Map<String, Object> customAttributes) {
        WingifyUserContext context = new WingifyUserContext();
        context.setId("user-1");
        if (customVariables != null) {
            context.setCustomVariables(customVariables);
        }
        if (customAttributes != null) {
            context.setCustomAttributes(customAttributes);
        }
        return context;
    }

    /**
     * Builds a service container and primes its segmentation evaluator with the given context,
     * which is what the SDK does for every getFlag call.
     *
     * @param settings The settings the container should serve.
     * @param context  The user context the evaluator reads custom attributes from.
     * @return The ready to use service container.
     */
    private ServiceContainer buildServiceContainer(Settings settings, WingifyUserContext context) {
        SettingsManager settingsManager = new SettingsManager(initOptions, loggerService);
        ServiceContainer serviceContainer = new ServiceContainer(
                context.getId(),
                loggerService,
                settingsManager,
                initOptions,
                mock(BatchEventQueue.class),
                settings);
        serviceContainer.getSegmentationManager().setContextualData(serviceContainer, buildFeature(), context);
        return serviceContainer;
    }

    /**
     * Builds a service container for a full getFlag call, without priming the segmentation evaluator.
     *
     * @param settings The settings the container should serve.
     * @param context  The user context for this call.
     * @return The ready to use service container.
     */
    private ServiceContainer buildGetFlagServiceContainer(Settings settings, WingifyUserContext context) {
        SettingsUtil.processSettings(settings, loggerService);
        SettingsManager settingsManager = new SettingsManager(initOptions, loggerService);
        return new ServiceContainer(
                context.getId(),
                loggerService,
                settingsManager,
                initOptions,
                batchEventQueue,
                settings);
    }

    /**
     * Runs the given segment DSL through the segmentation manager without any custom variables.
     *
     * @param serviceContainer The container holding the primed segmentation manager.
     * @param dsl              The segment DSL as a JSON string.
     * @return Boolean indicating whether the segment matched.
     */
    private boolean validate(ServiceContainer serviceContainer, String dsl) {
        return validate(serviceContainer, dsl, new HashMap<>());
    }

    /**
     * Runs the given segment DSL through the segmentation manager with the given custom variables.
     *
     * @param serviceContainer The container holding the primed segmentation manager.
     * @param dsl              The segment DSL as a JSON string.
     * @param customVariables  The custom variables used by custom_variable conditions.
     * @return Boolean indicating whether the segment matched.
     */
    private boolean validate(ServiceContainer serviceContainer, String dsl, Map<String, Object> customVariables) {
        return serviceContainer.getSegmentationManager().validateSegmentation(dsl, customVariables);
    }

    /**
     * Builds the variation shown payload and returns the visitor properties it carries.
     *
     * @param serviceContainer The container used to build the payload.
     * @param context          The user context whose registered keys should be sent.
     * @return Map of visitor properties present on the payload.
     */
    private Map<String, Object> buildVariationShownVisitorProps(ServiceContainer serviceContainer, WingifyUserContext context) {
        EventArchPayload payload = NetworkUtil.getTrackUserPayloadData(
                serviceContainer,
                EventEnum.WINGIFY_VARIATION_SHOWN.getValue(),
                CAMPAIGN_ID,
                VARIATION_ID,
                context);
        return payload.getD().getVisitor().getProps();
    }

    /**
     * Returns the visitor properties from the first holdout impression in a matched-holdouts result.
     *
     * @param holdoutResult The map returned by {@code HoldoutUtil.getMatchedHoldouts}.
     * @return Map of visitor properties present on the holdout payload.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> holdoutVisitorProps(Map<String, Object> holdoutResult) {
        List<EventArchPayload> holdoutPayloads = (List<EventArchPayload>) holdoutResult.get("holdoutPayloads");
        return holdoutPayloads.get(0).getD().getVisitor().getProps();
    }

    /**
     * Returns the visitor properties from the queued impact impression.
     *
     * @return Map of visitor properties present on the impact payload.
     */
    private Map<String, Object> impactVisitorProps() {
        ArgumentCaptor<EventArchPayload> captor = ArgumentCaptor.forClass(EventArchPayload.class);
        verify(batchEventQueue, atLeastOnce()).enqueue(captor.capture());
        for (EventArchPayload payload : captor.getAllValues()) {
            if (IMPACT_CAMPAIGN_ID.equals(payload.getD().getEvent().getProps().getId())) {
                return payload.getD().getVisitor().getProps();
            }
        }
        throw new AssertionError("Impact impression was not queued");
    }

    /**
     * Builds a rollout campaign whose only variation carries the given segment.
     *
     * @param segments The segment the rollout rule should be evaluated against.
     * @return The rollout campaign.
     */
    private Campaign buildRolloutCampaign(Map<String, Object> segments) {
        Variation variation = new Variation();
        variation.setId(VARIATION_ID);
        variation.setName("Rollout");
        variation.setWeight(100);
        variation.setSegments(segments);

        Campaign campaign = new Campaign();
        campaign.setId(CAMPAIGN_ID);
        campaign.setType(CampaignTypeEnum.ROLLOUT.getValue());
        campaign.setKey("featureFlag4_rolloutRule1");
        campaign.setName("Feature Flag 4 : Rollout");
        campaign.setRuleKey("rolloutRule1");
        campaign.setStatus("RUNNING");
        campaign.setPercentTraffic(100);
        campaign.setVariations(new ArrayList<>(Collections.singletonList(variation)));
        return campaign;
    }

    /**
     * Builds a rollout whose audience fails for this user, while the force list includes them.
     *
     * @param context The user who should be forced onto the variation.
     * @return The forced rollout campaign.
     */
    private Campaign buildForcedRolloutCampaign(WingifyUserContext context) {
        String userHash = UUIDUtils.getUUID(context.getId(), ACCOUNT_ID.toString());
        Campaign campaign = buildRolloutCampaign(segment("{\"or\":[{\"custom_variable\":{\"price\":\"999\"}}]}"));
        campaign.setIsForcedVariationEnabled(true);
        campaign.setPercentTraffic(0);
        campaign.getVariations().get(0).setWhitelistedSegments(
                segment("{\"or\":[{\"user\":\"" + userHash + "\"}]}"));
        return campaign;
    }

    /**
     * Builds the rollout rule that links the feature to the rollout campaign.
     *
     * @return The rollout rule.
     */
    private Rule buildRolloutRule() {
        Rule rule = new Rule();
        rule.setType(CampaignTypeEnum.ROLLOUT.getValue());
        rule.setCampaignId(CAMPAIGN_ID);
        rule.setVariationId(VARIATION_ID);
        return rule;
    }

    /**
     * Builds the feature the campaigns and holdouts in these tests belong to.
     *
     * @return The feature.
     */
    private Feature buildFeature() {
        Feature feature = new Feature();
        feature.setId(FEATURE_ID);
        feature.setKey("featureFlag4");
        feature.setName("Feature Flag 4");
        feature.setStatus("ON");
        feature.setIsGatewayServiceRequired(false);
        feature.setRules(new ArrayList<>());
        return feature;
    }

    /**
     * Builds settings holding a single global holdout with the given segment.
     *
     * @param segments The segment the holdout should be evaluated against.
     * @return The settings carrying the holdout.
     */
    private Settings buildSettingsWithHoldout(Map<String, Object> segments) {
        Holdout holdout = new Holdout();
        holdout.setId(HOLDOUT_ID);
        holdout.setName("holdout-1");
        holdout.setIsGlobal(true);
        holdout.setPercentTraffic(100);
        holdout.setFeatureIds(Collections.singletonList(FEATURE_ID));
        holdout.setSegments(segments);

        Settings settings = new Settings();
        settings.setAccountId(ACCOUNT_ID);
        settings.setSdkKey(SDK_KEY);
        settings.setCampaigns(new ArrayList<>());
        settings.setFeatures(new ArrayList<>());
        settings.setHoldouts(new ArrayList<>(Collections.singletonList(holdout)));
        return settings;
    }

    /**
     * Builds settings with a rollout audience and an impact campaign, so getFlag sends an impact impression
     * whether the user gets the feature or not.
     *
     * @param segments The segment the rollout rule should be evaluated against.
     * @return The settings carrying the feature, rollout and impact campaign.
     */
    private Settings buildSettingsWithImpact(Map<String, Object> segments) {
        Campaign campaign = buildRolloutCampaign(segments);
        campaign.setSegments(new HashMap<>());

        Feature feature = buildFeature();
        feature.setRules(new ArrayList<>(Collections.singletonList(buildRolloutRule())));
        ImpactCampaign impactCampaign = new ImpactCampaign();
        impactCampaign.setCampaignId(IMPACT_CAMPAIGN_ID);
        impactCampaign.setType("IMPACT");
        feature.setImpactCampaign(impactCampaign);

        Settings settings = new Settings();
        settings.setAccountId(ACCOUNT_ID);
        settings.setSdkKey(SDK_KEY);
        settings.setCampaigns(new ArrayList<>(Collections.singletonList(campaign)));
        settings.setFeatures(new ArrayList<>(Collections.singletonList(feature)));
        settings.setHoldouts(new ArrayList<>());
        return settings;
    }

    /**
     * Parses a segment DSL JSON string into the map shape the models expect.
     *
     * @param dsl The segment DSL as a JSON string.
     * @return Map representation of the segment.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> segment(String dsl) {
        try {
            return com.wingify.WingifyClient.objectMapper.readValue(dsl, Map.class);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid segment DSL: " + dsl, exception);
        }
    }

    /**
     * Builds a custom variables map from alternating key and value arguments.
     *
     * @param keyValuePairs Alternating keys and values.
     * @return Map of custom variables.
     */
    private Map<String, Object> variables(String... keyValuePairs) {
        return toMap(keyValuePairs);
    }

    /**
     * Builds a custom attributes map from alternating key and value arguments.
     *
     * @param keyValuePairs Alternating keys and values.
     * @return Map of custom attributes.
     */
    private Map<String, Object> attributes(String... keyValuePairs) {
        return toMap(keyValuePairs);
    }

    /**
     * Converts alternating key and value arguments into a map.
     *
     * @param keyValuePairs Alternating keys and values.
     * @return Map built from the given pairs.
     */
    private Map<String, Object> toMap(String... keyValuePairs) {
        Map<String, Object> map = new HashMap<>();
        for (int index = 0; index < keyValuePairs.length; index += 2) {
            map.put(keyValuePairs[index], keyValuePairs[index + 1]);
        }
        return map;
    }
}
