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
import com.wingify.enums.CampaignTypeEnum;
import com.wingify.enums.EventEnum;
import com.wingify.models.Campaign;
import com.wingify.models.Feature;
import com.wingify.models.Settings;
import com.wingify.models.Variation;
import com.wingify.models.user.WingifyInitOptions;
import com.wingify.models.user.WingifyUserContext;
import com.wingify.services.BatchEventQueue;
import com.wingify.services.CampaignDecisionService;
import com.wingify.services.LoggerService;
import com.wingify.services.SettingsManager;
import com.wingify.utils.NetworkUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Unit tests for post-segmentation variables set on a context that carries only custom variables.
 *
 * <p>Covers the registered keys being sent as visitor properties on the variation shown event,
 * without any custom attributes involved.</p>
 */
public class PostSegmentationVariablesTest {

    private static final String SDK_KEY = "test-sdk-key";
    private static final Integer ACCOUNT_ID = 1234;
    private static final Integer CAMPAIGN_ID = 4;
    private static final Integer VARIATION_ID = 1;
    private static final Integer FEATURE_ID = 4;

    private LoggerService loggerService;
    private WingifyInitOptions initOptions;

    @BeforeEach
    public void setUp() {
        loggerService = new LoggerService(new HashMap<>());
        initOptions = new WingifyInitOptions();
        initOptions.setSdkKey(SDK_KEY);
        initOptions.setAccountId(ACCOUNT_ID);
    }

    /**
     * Checks that with only custom variables, the keys registered for post-segmentation are sent on the
     * variation shown event, while unregistered custom variables and unknown keys are left out.
     */
    @Test
    @DisplayName("Only registered custom variables should be sent on the variation shown event")
    public void registeredCustomVariablesAreSentOnVariationShown() {
        Map<String, Object> customVariables = new HashMap<>();
        customVariables.put("age", 25);
        customVariables.put("country", "IN");
        customVariables.put("device", "mobile");
        WingifyUserContext context = buildContext(customVariables);
        // "city" is registered but missing from custom variables, so it has nothing to send
        context.setPostSegmentationVariables(new ArrayList<>(Arrays.asList("age", "country", "city")));
        ServiceContainer serviceContainer = buildServiceContainer(context);

        // the user qualifies through a custom_variable segment, the normal path before the event is sent
        Campaign campaign = buildRolloutCampaign(segment("{\"or\":[{\"custom_variable\":{\"age\":\"25\"}}]}"));
        assertTrue(new CampaignDecisionService().getPreSegmentationDecision(campaign, context, serviceContainer));

        // no custom attributes on the context, so the registered list stays as the caller set it
        assertEquals(Arrays.asList("age", "country", "city"), context.getPostSegmentationVariables());

        Map<String, Object> visitorProps = buildVariationShownVisitorProps(serviceContainer, context);
        assertEquals(25, visitorProps.get("age"));
        assertEquals("IN", visitorProps.get("country"));
        // unregistered custom variables and keys without a value must not be sent
        assertFalse(visitorProps.containsKey("device"));
        assertFalse(visitorProps.containsKey("city"));
    }

    /**
     * Checks that custom variables are not sent on the variation shown event when no key is registered.
     */
    @Test
    @DisplayName("Custom variables should not be sent when no post-segmentation key is registered")
    public void customVariablesAreNotSentWithoutRegisteredKeys() {
        Map<String, Object> customVariables = new HashMap<>();
        customVariables.put("age", 25);
        customVariables.put("country", "IN");
        WingifyUserContext context = buildContext(customVariables);
        ServiceContainer serviceContainer = buildServiceContainer(context);

        Map<String, Object> visitorProps = buildVariationShownVisitorProps(serviceContainer, context);

        // custom variables are only sent once the caller opts in by registering the key
        assertFalse(visitorProps.containsKey("age"));
        assertFalse(visitorProps.containsKey("country"));
    }

    /**
     * Builds a user context carrying only the given custom variables.
     *
     * @param customVariables Custom variables for the context.
     * @return The user context to run the assertions against.
     */
    private WingifyUserContext buildContext(Map<String, Object> customVariables) {
        WingifyUserContext context = new WingifyUserContext();
        context.setId("user-1");
        context.setCustomVariables(customVariables);
        return context;
    }

    /**
     * Builds a service container and primes its segmentation evaluator with the given context,
     * which is what the SDK does for every getFlag call.
     *
     * @param context The user context the evaluator reads from.
     * @return The ready to use service container.
     */
    private ServiceContainer buildServiceContainer(WingifyUserContext context) {
        ServiceContainer serviceContainer = new ServiceContainer(
                context.getId(),
                loggerService,
                new SettingsManager(initOptions, loggerService),
                initOptions,
                mock(BatchEventQueue.class),
                new Settings());
        serviceContainer.getSegmentationManager().setContextualData(serviceContainer, buildFeature(), context);
        return serviceContainer;
    }

    /**
     * Builds the variation shown payload and returns the visitor properties it carries.
     *
     * @param serviceContainer The container used to build the payload.
     * @param context          The user context whose registered keys should be sent.
     * @return Map of visitor properties present on the payload.
     */
    private Map<String, Object> buildVariationShownVisitorProps(ServiceContainer serviceContainer, WingifyUserContext context) {
        return NetworkUtil.getTrackUserPayloadData(
                serviceContainer,
                EventEnum.WINGIFY_VARIATION_SHOWN.getValue(),
                CAMPAIGN_ID,
                VARIATION_ID,
                context).getD().getVisitor().getProps();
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
     * Builds the feature the campaign in these tests belongs to.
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
}
