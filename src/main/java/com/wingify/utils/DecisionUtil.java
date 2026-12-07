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

import java.util.*;

import com.wingify.WingifyClient;
import com.wingify.ServiceContainer;
import com.wingify.constants.Constants;
import com.wingify.decorators.StorageDecorator;
import com.wingify.enums.CampaignTypeEnum;
import com.wingify.enums.StatusEnum;
import com.wingify.models.*;
import com.wingify.models.user.WingifyUserContext;
import com.wingify.packages.decision_maker.DecisionMaker;
import com.wingify.packages.logger.enums.LogLevelEnum;
import com.wingify.packages.segmentation_evaluator.core.SegmentationManager;
import com.wingify.services.CampaignDecisionService;
import com.wingify.services.LoggerService;
import com.wingify.services.StorageService;

import static com.wingify.utils.CampaignUtil.*;

public class DecisionUtil {
    /**
     * This method is used to evaluate the rule for a given feature and campaign.
     * @param serviceContainer  ServiceContainer object containing the service container.
     * @param feature   FeatureModel object containing the feature settings.
     * @param campaign  CampaignModel object containing the campaign settings.
     * @param context  WingifyUserContext object containing the user context.
     * @param evaluatedFeatureMap  Map containing the evaluated feature map.
     * @param megGroupWinnerCampaigns  Map containing the MEG group winner campaigns.
     * @param storageService  Storage service for data persistence.
     * @param decision  Map containing the decision object.
     * @return   Map containing the result of the evaluation.
     */
    public static Map<String, Object> checkWhitelistingAndPreSeg(
            ServiceContainer serviceContainer,
            Feature feature,
            Campaign campaign,
            WingifyUserContext context,
            Map<String, Object> evaluatedFeatureMap,
            Map<Integer, String> megGroupWinnerCampaigns,
            StorageService storageService,
            Map<String, Object> decision) {

        String wingifyUserId = UUIDUtils.getUUID(context.getId(), serviceContainer.getWingifyInitOptions().getAccountId().toString());
        int campaignId = campaign.getId();

        // Force/whitelist for Testing (AB), Rollout, and Personalize when enabled
        if (isForceWhitelistingEligible(campaign)) {
            // Rollout/Personalize force lists store UUID hashes; Testing keeps plain ids unless isUserListEnabled
            context.setVariationTargetingVariables(
                    new HashMap<String, Object>() {{
                        putAll(context.getVariationTargetingVariables());
                        put("_vwoUserId", forceMatchUserId(campaign, context.getId(), wingifyUserId));
                    }});

            decision.put("variationTargetingVariables", context.getVariationTargetingVariables()); // for integration

            if (campaign.getIsForcedVariationEnabled()) {
                // Forced OUT (Rollout only): user must not get this rollout at all
                if (isRolloutCampaign(campaign)
                        && isUserOnRolloutForceOffList(campaign, context, serviceContainer)) {
                    // Log that Forced OUT matched for this user
                    serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "WHITELISTING_FORCED_OFF", new HashMap<String, Object>() {{
                        put("userId", getUserIdForLogging(context));
                        put("ruleType", forceRuleTypeLabel(campaign));
                        put("campaignKey", forceCampaignKey(campaign));
                    }});
                    return new HashMap<String, Object>() {{
                        put("preSegmentationResult", false);
                        put("whitelistedObject", null);
                    }};
                }

                Map<String, Object> whitelistedVariation = checkCampaignWhitelisting(campaign, context, serviceContainer);
                if (whitelistedVariation != null) {
                    return new HashMap<String, Object>() {{
                        put("preSegmentationResult", true);
                        put("whitelistedObject", whitelistedVariation.get("variation"));
                    }};
                }
            } else {
                serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "WHITELISTING_SKIP", new HashMap<String, Object>() {{
                    put("userId", getUserIdForLogging(context));
                    put("ruleType", forceRuleTypeLabel(campaign));
                    put("campaignKey", forceCampaignKey(campaign));
                    put("variation", "");
                }});
            }
        }

        // set _vwoUserId for custom variables
        context.setCustomVariables(
                new HashMap<String, Object>() {{
                    putAll(context.getCustomVariables());
                    put("_vwoUserId", campaign.getIsUserListEnabled() ? wingifyUserId : context.getId());
                }});


        decision.put("customVariables", context.getCustomVariables()); // for integration

        // Check if RUle being evaluated is part of Mutually Exclusive Group
        String groupId = CampaignUtil.getGroupDetailsIfCampaignPartOfIt(serviceContainer.getSettings(), campaign.getId(), campaign.getType().equals(CampaignTypeEnum.PERSONALIZE.getValue()) ? campaign.getVariations().get(0).getId() : -1).get("groupId");
        if (groupId != null && !groupId.isEmpty()) {
            // check if the group is already evaluated for the user
            String groupWinnerCampaignId = megGroupWinnerCampaigns.get(Integer.parseInt(groupId));
            if (groupWinnerCampaignId != null && !groupWinnerCampaignId.isEmpty()) {
                if (campaign.getType().equals(CampaignTypeEnum.AB.getValue())) {
                    if (groupWinnerCampaignId.equals(String.valueOf(campaignId))) {
                        // If the campaign is the winner of the MEG, return true
                        return new HashMap<String, Object>() {{
                            put("preSegmentationResult", true);
                            put("whitelistedObject", null);
                        }};
                    }
                } else if (campaign.getType().equals(CampaignTypeEnum.PERSONALIZE.getValue())) {
                    // if personalise then check if the reqeusted variation is the winner
                    if (groupWinnerCampaignId.equals(campaign.getId() + "_" + campaign.getVariations().get(0).getId())) {
                        // If the campaign is the winner of the MEG, return true
                        return new HashMap<String, Object>() {{
                            put("preSegmentationResult", true);
                            put("whitelistedObject", null);
                        }};
                    }
                }
                // If the campaign is not the winner of the MEG, return false
                return new HashMap<String, Object>() {{
                    put("preSegmentationResult", false);
                    put("whitelistedObject", null);
                }};
            } else {
                // check in storage if the group is already evaluated for the user
                Map<String, Object> storedDataMap = new StorageDecorator().getFeatureFromStorage(Constants.WINGIFY_META_MEG_KEY + groupId, context, storageService, serviceContainer);
                try {
                    String storageMapAsString = WingifyClient.objectMapper.writeValueAsString(storedDataMap);
                    Storage storedData = WingifyClient.objectMapper.readValue(storageMapAsString, Storage.class);
                    if (storedData != null && storedData.getExperimentId() != null && storedData.getExperimentKey() != null) {
                        serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "MEG_CAMPAIGN_FOUND_IN_STORAGE", new HashMap<String, Object>(){
                            {
                                put("campaignKey", storedData.getExperimentKey());
                                put("userId", context.getId());
                            }
                        });
                        if (storedData.getExperimentId() == campaignId) {
                            if (campaign.getType().equals(CampaignTypeEnum.PERSONALIZE.getValue())) {
                                // if personalise then check if the reqeusted variation is the winner
                                if (storedData.getExperimentVariationId().equals(campaign.getVariations().get(0).getId())) {
                                    return new HashMap<String, Object>() {{
                                        put("preSegmentationResult", true);
                                        put("whitelistedObject", null);
                                    }};
                                } else {
                                    // store the campaign in local cache, so that it can be used later without looking into user storage again
                                    megGroupWinnerCampaigns.put(Integer.parseInt(groupId), storedData.getExperimentId() + "_" + storedData.getExperimentVariationId());
                                    return new HashMap<String, Object>() {{
                                        put("preSegmentationResult", false);
                                        put("whitelistedObject", null);
                                    }};
                                }
                            } else {
                                // return the campaign if the called campaignId matches
                                return new HashMap<String, Object>() {{
                                    put("preSegmentationResult", true);
                                    put("whitelistedObject", null);
                                }};
                            }
                        }
                        // if experimentId is not -1 then campaign is personalise campaign, store the details and return
                        if (storedData.getExperimentVariationId() != -1) {
                            megGroupWinnerCampaigns.put(Integer.parseInt(groupId), storedData.getExperimentId() + "_" + storedData.getExperimentVariationId());
                        } else {
                            // else store the campaignId only and return
                            megGroupWinnerCampaigns.put(Integer.parseInt(groupId), String.valueOf(storedData.getExperimentId()));
                        }
                        return new HashMap<String, Object>() {{
                            put("preSegmentationResult", false);
                            put("whitelistedObject", null);
                        }};
                    }
                } catch (Exception e) {
                    serviceContainer.getLoggerService().log(LogLevelEnum.ERROR, "ERROR_READING_DATA_FROM_STORAGE", new HashMap<String, Object>() {{
                        put("err", e.toString());
                        putAll(serviceContainer.getDebuggerService().getStandardDebugProps());
                    }});
                }
            }
        }

        // If Whitelisting is skipped/failed, Check campaign's pre-segmentation
        boolean isPreSegmentationPassed = new CampaignDecisionService().getPreSegmentationDecision(campaign, context, serviceContainer);

        if (isPreSegmentationPassed && groupId != null && !groupId.isEmpty()) {
            Variation variationModel = MegUtil.evaluateGroups(
                    serviceContainer,
                    feature,
                    Integer.parseInt(groupId),
                    evaluatedFeatureMap,
                    context,
                    storageService
            );
            // this condition would be true only when the current campaignId match with group winner campaignId
            // for personalise campaign, all personalise variations have same campaignId, so we check for campaignId_variationId
            if (variationModel != null && variationModel.getId() != null && variationModel.getId().equals(campaignId)) {
                // if campaign is AB then return true
                if (Objects.equals(variationModel.getType(), CampaignTypeEnum.AB.getValue())) {
                    return new HashMap<String, Object>() {{
                        put("preSegmentationResult", true);
                        put("whitelistedObject", null);
                    }};
                } else {
                    // if personalise then check if the requested variation is the winner
                    if (variationModel.getVariations().get(0).getId().equals(campaign.getVariations().get(0).getId())) {
                        return new HashMap<String, Object>() {{
                            put("preSegmentationResult", true);
                            put("whitelistedObject", null);
                        }};
                    } else {
                        // store the campaign in local cache, so that it can be used later
                        megGroupWinnerCampaigns.put(Integer.parseInt(groupId), variationModel.getId() + "_" + variationModel.getVariations().get(0).getId());
                        return new HashMap<String, Object>() {{
                            put("preSegmentationResult", false);
                            put("whitelistedObject", null);
                        }};
                    }
                }
            } else if (variationModel != null && variationModel.getId() != null) { // when there is a winner but not the current campaign
                if (variationModel.getType().equals(CampaignTypeEnum.AB.getValue())) {
                    // if campaign is AB then store only the campaignId
                    megGroupWinnerCampaigns.put(Integer.parseInt(groupId), String.valueOf(variationModel.getId()));
                } else {
                    // if campaign is personalise then store the campaignId_variationId
                    megGroupWinnerCampaigns.put(Integer.parseInt(groupId), variationModel.getId() + "_" + variationModel.getVariations().get(0).getId());
                }
                return new HashMap<String, Object>() {{
                    put("preSegmentationResult", false);
                    put("whitelistedObject", null);
                }};
            }
            // store -1 if no winner found, so that we don't evaluate the group again as the result would be the same for the current getFlag call
            megGroupWinnerCampaigns.put(Integer.parseInt(groupId), String.valueOf(-1));
            return new HashMap<String, Object>() {{
                put("preSegmentationResult", false);
                put("whitelistedObject", null);
            }};
        }
        return new HashMap<String, Object>() {{
            put("preSegmentationResult", isPreSegmentationPassed);
            put("whitelistedObject", null);
        }};
    }

    /**
     * This method is used to evaluate the traffic for a given campaign and get the variation.
     * @param serviceContainer  ServiceContainer object containing the service container.
     * @param campaign  CampaignModel object containing the campaign settings.
     * @param context   WingifyUserContext object containing user information.
     * @return  VariationModel object containing the variation details.
     */
    public static Variation evaluateTrafficAndGetVariation(
            ServiceContainer serviceContainer,
            Campaign campaign,
            WingifyUserContext context) {

        // Get the variation allotted to the user
        Variation variation = new CampaignDecisionService().getVariationAllotted(context, serviceContainer.getWingifyInitOptions().getAccountId().toString(), campaign, serviceContainer);
        if (variation == null) {
            serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "USER_CAMPAIGN_BUCKET_INFO", new HashMap<String, Object>() {{
                put("userId", getUserIdForLogging(context));
                put("campaignKey", campaign.getType().equals(CampaignTypeEnum.AB.getValue()) ? campaign.getKey() : campaign.getName() + "_" + campaign.getRuleKey());
                put("status", "did not get any variation");
            }});
            return null;
        }

        serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "USER_CAMPAIGN_BUCKET_INFO", new HashMap<String, Object>() {{
            put("userId", getUserIdForLogging(context));
            put("campaignKey", campaign.getType().equals(CampaignTypeEnum.AB.getValue()) ? campaign.getKey() : campaign.getName() + "_" + campaign.getRuleKey());
            put("status", "got variation: " + variation.getName());
        }});
        return variation;
    }

    /**
     * Check for whitelisting and log the result.
     *
     * @param campaign         Campaign object
     * @param context          Context object containing user information
     * @param serviceContainer Service container
     * @return Whitelisted variation map or null if not whitelisted
     */
    private static Map<String, Object> checkCampaignWhitelisting(Campaign campaign, WingifyUserContext context, ServiceContainer serviceContainer) {
        Map<String, Object> whitelistingResult = evaluateWhitelisting(campaign, context, serviceContainer);
        StatusEnum status = whitelistingResult != null ? StatusEnum.PASSED : StatusEnum.FAILED;
        String variationName = whitelistingResult != null ? (String) whitelistingResult.get("variationName") : null;
        String variationString = (variationName != null && !variationName.isEmpty()) ? "for variation: " + variationName : "";
        serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "WHITELISTING_STATUS", new HashMap<String, Object>() {{
            put("userId", getUserIdForLogging(context));
            put("ruleType", forceRuleTypeLabel(campaign));
            put("campaignKey", forceCampaignKey(campaign));
            put("status", status.getStatus());
            put("variationString", variationString);
        }});
        return whitelistingResult;
    }

    /**
     * Log label for force/whitelist messages (parity with Testing "experiment").
     *
     * @param campaign Campaign being evaluated
     * @return rule type label used in WHITELISTING_* messages
     */
    private static String forceRuleTypeLabel(Campaign campaign) {
        if (Objects.equals(campaign.getType(), CampaignTypeEnum.ROLLOUT.getValue())) {
            return "rollout";
        }
        if (Objects.equals(campaign.getType(), CampaignTypeEnum.PERSONALIZE.getValue())) {
            return "personalize";
        }
        return "experiment";
    }

    /**
     * Campaign key used in force/whitelist log messages.
     *
     * @param campaign Campaign being evaluated
     * @return campaign key string for logs
     */
    private static String forceCampaignKey(Campaign campaign) {
        // for AB campaign, return the key
        if (Objects.equals(campaign.getType(), CampaignTypeEnum.AB.getValue())) {
            return campaign.getKey();
        }
        // for other campaigns, return the name and rule key
        String campaignName = campaign.getName() != null ? campaign.getName() : "";
        String ruleKey = campaign.getRuleKey() != null ? campaign.getRuleKey() : "";
        if (!campaignName.isEmpty() && !ruleKey.isEmpty()) {
            return campaignName + "_" + ruleKey;
        }
        if (campaign.getKey() != null) {
            return campaign.getKey();
        }
        // if both name and rule key are empty, return the key
        return !ruleKey.isEmpty() ? ruleKey : campaignName;
    }

    /**
     * Whether this campaign is a Rollout rule.
     *
     * @param campaign Campaign being evaluated
     * @return true for FLAG_ROLLOUT
     */
    private static boolean isRolloutCampaign(Campaign campaign) {
        return Objects.equals(campaign.getType(), CampaignTypeEnum.ROLLOUT.getValue());
    }

    /**
     * Rollout-only: true when the user is on the Forced OUT list in {@code whitelistedSegments}.
     * Personalize has Forced IN only (no {@code not} / Forced OUT list).
     * BE encodes Forced OUT as a {@code not} operand around a comma-separated user hash list.
     *
     * @param campaign         Rollout campaign
     * @param context          User context (must already have {@code _vwoUserId} set)
     * @param serviceContainer Service container
     * @return true if this user must be hard-excluded from the rollout rule
     */
    private static boolean isUserOnRolloutForceOffList(
            Campaign campaign,
            WingifyUserContext context,
            ServiceContainer serviceContainer) {
        // Forced OUT applies only to Rollout
        if (!isRolloutCampaign(campaign)) {
            return false;
        }
        // Need the first variation that holds whitelistedSegments
        if (campaign.getVariations() == null || campaign.getVariations().isEmpty()) {
            return false;
        }
        Map<String, Object> rolloutForceSegments = campaign.getVariations().get(0).getWhitelistedSegments();
        // No force list configured
        if (rolloutForceSegments == null || rolloutForceSegments.isEmpty()) {
            return false;
        }

        // Pull out every "not" block — that is the Forced OUT user list
        List<Object> rolloutForceOffOperands = new ArrayList<>();
        collectRolloutForceOffNotOperands(rolloutForceSegments, rolloutForceOffOperands);
        if (rolloutForceOffOperands.isEmpty()) {
            return false;
        }

        // Match current user (_vwoUserId) against each Forced OUT list
        Map<String, Object> targetingVariables = (Map<String, Object>) context.getVariationTargetingVariables();
        for (Object rolloutForceOffOperand : rolloutForceOffOperands) {
            // Skip malformed "not" operands that are not DSL objects
            if (!(rolloutForceOffOperand instanceof Map)) {
                continue;
            }
            if (serviceContainer.getSegmentationManager().validateSegmentation(rolloutForceOffOperand, targetingVariables)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Collects every value under a {@code not} key in Rollout force-list DSL (Forced OUT lists only).
     *
     * @param node    Current DSL node (Map / List / other)
     * @param results Accumulator for {@code not} operand values
     */
    @SuppressWarnings("unchecked")
    private static void collectRolloutForceOffNotOperands(Object node, List<Object> results) {
        // Walk map keys and pick up any "not" Forced OUT blocks
        if (node instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) node;
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                // Found a Forced OUT list — keep its inner operand
                if ("not".equals(entry.getKey())) {
                    results.add(entry.getValue());
                }
                // Keep searching nested maps/lists for more "not" blocks
                collectRolloutForceOffNotOperands(entry.getValue(), results);
            }
        } else if (node instanceof List) {
            // Each list item may itself contain a "not"
            for (Object item : (List<?>) node) {
                collectRolloutForceOffNotOperands(item, results);
            }
        }
    }

    /**
     * Whether this campaign type supports force/whitelisting evaluation.
     *
     * @param campaign Campaign being evaluated
     * @return true if AB, Rollout, or Personalize
     */
    private static boolean isForceWhitelistingEligible(Campaign campaign) {
        String type = campaign.getType();
        return Objects.equals(type, CampaignTypeEnum.AB.getValue())
                || Objects.equals(type, CampaignTypeEnum.ROLLOUT.getValue())
                || Objects.equals(type, CampaignTypeEnum.PERSONALIZE.getValue());
    }

    /**
     * User id compared against force lists in variation targeting variables.
     * Rollout / Personalize always use the hashed UUID (settings store hashed ids).
     * Testing (AB) uses the hashed id only when {@code isUserListEnabled}; otherwise the raw user id.
     *
     * @param campaign    Campaign being evaluated
     * @param userId      Raw user id from context
     * @param wingifyUserId Precomputed UUIDUtils.getUUID hash
     * @return id to put into {@code _vwoUserId}
     */
    private static String forceMatchUserId(Campaign campaign, String userId, String wingifyUserId) {
        String type = campaign.getType();
        // for Rollout and Personalize, return the hashed userId
        if (Objects.equals(type, CampaignTypeEnum.ROLLOUT.getValue())
                || Objects.equals(type, CampaignTypeEnum.PERSONALIZE.getValue())) {
            return wingifyUserId;
        }
        // for Testing (AB), return the raw userId if isUserListEnabled is false
        return campaign.getIsUserListEnabled() ? wingifyUserId : userId;
    }

    /**
     * Evaluate whitelisting for a campaign.
     * Rollout / Personalize use {@code variations[0].whitelistedSegments}; Testing uses variation {@code segments}.
     *
     * @param campaign         Campaign object
     * @param context          Context object containing user information
     * @param serviceContainer Service container
     * @return Whitelisted variation map or null if not whitelisted
     */
    private static Map<String, Object> evaluateWhitelisting(Campaign campaign, WingifyUserContext context, ServiceContainer serviceContainer) {
        // Rollout / Personalize: force list lives on variations[0].whitelistedSegments
        if (Objects.equals(campaign.getType(), CampaignTypeEnum.ROLLOUT.getValue())
                || Objects.equals(campaign.getType(), CampaignTypeEnum.PERSONALIZE.getValue())) {
            return evaluateVariationWhitelistedSegments(campaign, context, serviceContainer);
        }

        // Testing (AB): variation-level segments (unchanged)
        List<Variation> targetedVariations = new ArrayList<>();

        for (Variation variation : campaign.getVariations()) {
            if (variation.getSegments() != null && variation.getSegments().isEmpty()) {
                serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "WHITELISTING_SKIP", new HashMap<String, Object>() {{
                    put("userId", getUserIdForLogging(context));
                    put("ruleType", forceRuleTypeLabel(campaign));
                    put("campaignKey", forceCampaignKey(campaign));
                    put("variation", variation.getName() != null && !variation.getName().isEmpty() ? "for variation: " + variation.getName() : "");
                }});
                continue;
            }

            if (variation.getSegments() != null) {
                // validate the segmentation
                boolean segmentationResult = serviceContainer.getSegmentationManager().validateSegmentation(
                        variation.getSegments(),
                        (Map<String, Object>) context.getVariationTargetingVariables());

                if (segmentationResult) {
                    targetedVariations.add((Variation) FunctionUtil.cloneObject(variation));
                }
            }
        }

        Variation whitelistedVariation = null;

        if (targetedVariations.size() > 1) {
            scaleVariationWeights(targetedVariations);
            int currentAllocation = 0;
            int stepFactor = 0;
            for (Variation variation : targetedVariations) {
                stepFactor = assignRangeValues(variation, currentAllocation);
                currentAllocation += stepFactor;
            }
            whitelistedVariation = new CampaignDecisionService().getVariation(
                    targetedVariations,
                    new DecisionMaker().calculateBucketValue(getBucketingSeed(getBucketingId(context), campaign, null)));
        } else if (targetedVariations.size() == 1) {
            whitelistedVariation = targetedVariations.get(0);
        }

        return whitelistingResultMap(whitelistedVariation);
    }

    /**
     * Drop Forced OUT ({@code not}) nodes so a force-off-only list is not treated as Force On.
     * Returns null when nothing but Forced OUT remains.
     *
     * @param node Current DSL node (Map / List / other)
     * @return DSL with {@code not} nodes removed, or null when empty
     */
    @SuppressWarnings("unchecked")
    private static Object forceOnSegmentsOnly(Object node) {
        // Lists: strip each item and drop the ones that end up empty
        if (node instanceof List) {
            List<Object> kept = new ArrayList<>();
            for (Object item : (List<?>) node) {
                Object stripped = forceOnSegmentsOnly(item);
                if (stripped != null) {
                    kept.add(stripped);
                }
            }
            return kept.isEmpty() ? null : kept;
        }
        // Leaf values (e.g. comma-separated user hashes) are kept as-is
        if (!(node instanceof Map)) {
            return node;
        }

        // Maps: skip "not" keys and keep the stripped remainder of every other key
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : ((Map<String, Object>) node).entrySet()) {
            if ("not".equals(entry.getKey())) {
                continue;
            }
            Object stripped = forceOnSegmentsOnly(entry.getValue());
            if (stripped != null) {
                result.put(entry.getKey(), stripped);
            }
        }
        return result.isEmpty() ? null : result;
    }

    /**
     * Force On for Rollout / Personalize using {@link Variation#getWhitelistedSegments()}.
     * Rollout may also include Force Off ({@code not}); that is handled upstream as hard-exclude.
     * A list that contains only Force Off must not count as a whitelist pass.
     * Personalize supports Force On only; any {@code not} there is ignored rather than inverted.
     *
     * @param campaign         Campaign object
     * @param context          Context object containing user information
     * @param serviceContainer Service container
     * @return Whitelisted variation map or null if not forced on
     */
    private static Map<String, Object> evaluateVariationWhitelistedSegments(
            Campaign campaign,
            WingifyUserContext context,
            ServiceContainer serviceContainer) {
        // Nothing to force if the campaign has no variations
        if (campaign.getVariations() == null || campaign.getVariations().isEmpty()) {
            return null;
        }

        // Force On list lives on the first (only) variation
        Variation variation = campaign.getVariations().get(0);
        Map<String, Object> whitelistSegments = variation.getWhitelistedSegments();
        // Skip when force list is missing or empty
        if (whitelistSegments == null || whitelistSegments.isEmpty()) {
            serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "WHITELISTING_SKIP", new HashMap<String, Object>() {{
                put("userId", getUserIdForLogging(context));
                put("ruleType", forceRuleTypeLabel(campaign));
                put("campaignKey", forceCampaignKey(campaign));
                put("variation", "");
            }});
            return null;
        }

        // Forced OUT is a "not" list (Rollout applies it earlier as a hard exclude).
        // Evaluating that "not" here would pass every user who is not on the list and skip pre-segmentation.
        // Keep only the Forced IN clauses for this check.
        Object forceOnSegments = forceOnSegmentsOnly(whitelistSegments);
        if (!(forceOnSegments instanceof Map) || ((Map<?, ?>) forceOnSegments).isEmpty()) {
            return null;
        }

        // Match hashed _vwoUserId against whitelistedSegments (Force On)
        boolean segmentationResult = serviceContainer.getSegmentationManager().validateSegmentation(
                forceOnSegments,
                (Map<String, Object>) context.getVariationTargetingVariables());
        // Force On miss → fall through to normal audience + traffic
        if (!segmentationResult) {
            return null;
        }

        // Force On hit → return a clone of this variation
        return whitelistingResultMap((Variation) FunctionUtil.cloneObject(variation));
    }

    /**
     * Build the standard whitelisting result map from a variation.
     *
     * @param whitelistedVariation Variation to wrap, or null
     * @return map with variation / variationName / variationId, or null
     */
    private static Map<String, Object> whitelistingResultMap(Variation whitelistedVariation) {
        // No forced variation to wrap
        if (whitelistedVariation == null) {
            return null;
        }
        // Shape expected by checkCampaignWhitelisting / callers
        Map<String, Object> result = new HashMap<>();
        result.put("variation", whitelistedVariation);
        result.put("variationName", whitelistedVariation.getName());
        result.put("variationId", whitelistedVariation.getId());
        return result;
    }
}
