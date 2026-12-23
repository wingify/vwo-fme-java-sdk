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

import com.wingify.WingifyClient;
import com.wingify.ServiceContainer;
import com.wingify.decorators.StorageDecorator;
import com.wingify.enums.ApiEnum;
import com.wingify.enums.CampaignTypeEnum;
import com.wingify.enums.DebuggerCategoryEnum;
import com.wingify.enums.EventEnum;
import com.wingify.constants.Constants;
import com.wingify.models.*;
import com.wingify.models.request.EventArchPayload;
import com.wingify.models.user.GetFlag;
import com.wingify.models.user.WingifyUserContext;
import com.wingify.packages.logger.enums.LogLevelEnum;
import com.wingify.services.StorageService;
import com.wingify.utils.DebuggerServiceUtil;
import com.wingify.utils.NetworkUtil;
import com.wingify.utils.RetiredFlagUtil;
import com.wingify.utils.RuleEvaluationUtil;
import com.wingify.utils.HoldoutUtil;

import java.util.*;
import java.util.stream.Collectors;

import static com.wingify.utils.CampaignUtil.getVariationFromCampaignKey;
import static com.wingify.utils.DecisionUtil.evaluateTrafficAndGetVariation;
import static com.wingify.utils.FunctionUtil.*;
import static com.wingify.utils.ImpressionUtil.sendImpressionForVariationShown;
import static com.wingify.utils.ImpressionUtil.sendImpressionForVariationShownInBatch;
import static com.wingify.utils.ImpressionUtil.sendUsageTrackingEvent;
import static com.wingify.utils.PostSegmentationUtil.attachCustomAttributesForPostSegmentation;

public class GetFlagAPI {

    /**
     * This method is used to get the flag value for the given feature key.
     * @param featureKey Feature key for which flag value is to be fetched.
     * @param context  WingifyUserContext object containing the user context.
     * @param serviceContainer  ServiceContainer object containing the integrations.
     * @return GetFlag object containing the flag value.
     */
    public static GetFlag getFlag(String featureKey, WingifyUserContext context, ServiceContainer serviceContainer) {
        boolean shouldCheckForExperimentsRules = false;
        boolean isFlagEnabled = false;
        boolean isVariationShownFired = false;
        List<Variable> variablesToReturn = new ArrayList<Variable>();

        Map<String, Object> passedRulesInformation = new HashMap<>();
        Map<String, Object> evaluatedFeatureMap = new HashMap<>();
        List<EventArchPayload> batchPayloads = new ArrayList<>();
        List<Integer> notInHoldoutIds = new ArrayList<>();
        boolean isStoredDecision = false;

        // get feature object from feature key
        Feature feature = getFeatureFromKey(serviceContainer.getSettings(), featureKey);

        /**
         * Decision object to be sent for the integrations
         */
        Map<String, Object> decision = new HashMap<>();
        decision.put("featureName", feature != null ? feature.getName() : null);
        decision.put("featureId", feature != null ? feature.getId() : null);
        decision.put("featureKey", feature != null ? feature.getKey() : null);
        decision.put("userId", context != null ? context.getId() : null);
        decision.put("api", ApiEnum.GET_FLAG);

        // create debug event props
        Map<String, Object> standardDebugProps = new HashMap<>();
        standardDebugProps.put("an", ApiEnum.GET_FLAG.getValue());
        standardDebugProps.put("fk", featureKey);

        // add standard debug props to the debugger service
        serviceContainer.getDebuggerService().addStandardDebugProps(standardDebugProps);

        StorageService storageService = new StorageService();
        Map<String, Object> storedDataMap = new StorageDecorator().getFeatureFromStorage(featureKey, context, storageService, serviceContainer);

        // Check for stored holdout decision - validate against current settings
        try {
            String storageMapAsString = WingifyClient.objectMapper.writeValueAsString(storedDataMap);
            Storage storedData = WingifyClient.objectMapper.readValue(storageMapAsString, Storage.class);
            List<Integer> storedIsInHoldoutId = storedData != null ? storedData.getIsInHoldoutId() : null;
            if (storedIsInHoldoutId != null && !storedIsInHoldoutId.isEmpty() && feature != null) {
                List<Holdout> applicableHoldouts = HoldoutUtil.getApplicableHoldouts(serviceContainer.getSettings(), feature.getId());
                if (!applicableHoldouts.isEmpty()) {
                    for (Holdout holdout : applicableHoldouts) {
                        if (storedIsInHoldoutId.contains(holdout.getId())) {
                            serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "STORED_HOLDOUT_DECISION", new HashMap<String, Object>() {{
                                put("featureKey", featureKey);
                                put("userId", context.getId());
                                put("holdoutId", storedIsInHoldoutId.toString());
                            }});

                            // evaluate new holdouts, the evaluator has to be primed first as their segments are validated here
                            serviceContainer.getSegmentationManager().setContextualData(serviceContainer, feature, context);
                            Map<String, Object> holdoutResult = HoldoutUtil.getMatchedHoldouts(serviceContainer, feature, context, storedData);
                            List<Holdout> matchedHoldouts = (List<Holdout>) holdoutResult.get("matchedHoldouts");
                            List<Holdout> notMatchedHoldouts = (List<Holdout>) holdoutResult.get("notMatchedHoldouts");
                            List<EventArchPayload> holdoutPayloads = (List<EventArchPayload>) holdoutResult.get("holdoutPayloads");

                            List<Integer> updatedHoldoutIds = new ArrayList<>(storedIsInHoldoutId);
                            if (matchedHoldouts != null) {
                                for (Holdout mHoldout : matchedHoldouts) {
                                    if (!updatedHoldoutIds.contains(mHoldout.getId())) {
                                        updatedHoldoutIds.add(mHoldout.getId());
                                    }
                                }
                            }

                            List<Integer> storedNotInHoldoutId = storedData.getNotInHoldoutId() != null ? storedData.getNotInHoldoutId() : new ArrayList<>();
                            List<Integer> updatedNotInHoldoutIds = new ArrayList<>(storedNotInHoldoutId);
                            if (notMatchedHoldouts != null) {
                                for (Holdout nmHoldout : notMatchedHoldouts) {
                                    if (!updatedNotInHoldoutIds.contains(nmHoldout.getId())) {
                                        updatedNotInHoldoutIds.add(nmHoldout.getId());
                                    }
                                }
                            }

                            Map<String, Object> storageMap = new HashMap<>();
                            storageMap.put("featureKey", featureKey);
                            storageMap.put("userId", context.getId());
                            storageMap.put("isInHoldoutId", updatedHoldoutIds);
                            storageMap.put("notInHoldoutId", updatedNotInHoldoutIds);
                            new StorageDecorator().setDataInStorage(storageMap, storageService, serviceContainer);

                            if (holdoutPayloads != null && !holdoutPayloads.isEmpty()) {
                                // set isVariationShownFired to true since holdout impression has been fired
                                isVariationShownFired = true;
                                if (serviceContainer.getSettingsManager().isGatewayServiceProvided) {
                                    for (EventArchPayload payload : holdoutPayloads) {
                                        sendImpressionForVariationShown(serviceContainer, 
                                            payload.getD().getEvent().getProps().getId(), 
                                            Integer.parseInt(payload.getD().getEvent().getProps().getVariation()), 
                                            context, payload);
                                    }
                                } else {
                                    batchPayloads.addAll(holdoutPayloads);
                                }
                            }

                            // If we have batchPayloads, send them now before returning
                            if (!batchPayloads.isEmpty() && !serviceContainer.getSettingsManager().isGatewayServiceProvided) {
                                sendImpressionForVariationShownInBatch(batchPayloads, serviceContainer);
                            }
                            // case when flag is not enabled: send usage tracking - No newly added holdout impression set
                            if (!isVariationShownFired) {
                                if (serviceContainer.getSettings().getIsTrackingUsageEnabled()) {
                                    EventArchPayload usagePayload = NetworkUtil.getUsageTrackingPayloadData(
                                            serviceContainer,
                                            EventEnum.WINGIFY_FE_TRACK_USAGE.getValue(),
                                            context
                                    );
                                    sendUsageTrackingEvent(serviceContainer, context, usagePayload, featureKey);
                                }
                            }

                            return new GetFlag(false, new ArrayList<>(), context.getSessionId(), serviceContainer.getUuid());
                        }
                    }
                }
            }
        } catch (Exception e) {
            serviceContainer.getLoggerService().log(LogLevelEnum.ERROR, "ERROR_PARSING_HOLDOUT_DATA", new HashMap<String, Object>() {{
                put("err", e.getMessage());
                put("featureKey", featureKey);
                put("userId", context.getId());
            }});
        }

        /**
         * If feature is found in the storage, return the stored variation
         */
        try {
            String storageMapAsString = WingifyClient.objectMapper.writeValueAsString(storedDataMap);
            Storage storedData = WingifyClient.objectMapper.readValue(storageMapAsString, Storage.class);
            if (storedData != null && storedData.getExperimentVariationId() != null && !storedData.getExperimentVariationId().toString().isEmpty()) {
                if (storedData.getExperimentKey() != null && !storedData.getExperimentKey().isEmpty()) {
                    Variation variation = getVariationFromCampaignKey(serviceContainer.getSettings(), storedData.getExperimentKey(), storedData.getExperimentVariationId());
                    // If variation is found in settings, return the variation
                    if (variation != null) {
                        serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "STORED_VARIATION_FOUND", new HashMap<String, Object>() {
                            {
                                put("variationKey", variation.getName());
                                put("userId", context.getId());
                                put("experimentType", "experiment");
                                put("experimentKey", storedData.getExperimentKey());
                            }
                        });

                        // network calls for holdouts that are newly added in settings and are not present in storage
                        if (feature != null) {
                            List<Integer> updatedNotInHoldoutIds = HoldoutUtil.sendNetworkCallsForNotInHoldouts(serviceContainer, feature, context, storedData, storageService);
                            if (updatedNotInHoldoutIds != null) {
                                for(Integer id : updatedNotInHoldoutIds) {
                                    if(!notInHoldoutIds.contains(id)) notInHoldoutIds.add(id);
                                }
                            }
                        }
                        // send UsageTracking call when we return the stored variation
                        if (!isVariationShownFired) {
                            if (serviceContainer.getSettings().getIsTrackingUsageEnabled()) {
                                EventArchPayload usagePayload = NetworkUtil.getUsageTrackingPayloadData(
                                        serviceContainer,
                                        EventEnum.WINGIFY_FE_TRACK_USAGE.getValue(),
                                        context
                                );
                                sendUsageTrackingEvent(serviceContainer, context, usagePayload, featureKey);
                            }
                        }

                        return new GetFlag(true, variation.getVariables(), context.getSessionId(), serviceContainer.getUuid()); 
                    }
                }
            } else if (storedData != null && storedData.getRolloutKey() != null && !storedData.getRolloutKey().isEmpty() && storedData.getRolloutId() != null && !storedData.getRolloutId().toString().isEmpty()) {
                Variation variation = getVariationFromCampaignKey(serviceContainer.getSettings(), storedData.getRolloutKey(), storedData.getRolloutVariationId());
                // If variation is found in settings, evaluate experiment rules
                if (variation != null) {
                    serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "STORED_VARIATION_FOUND", new HashMap<String, Object>() {
                        {
                            put("variationKey", variation.getName());
                            put("userId", context.getId());
                            put("experimentType", "rollout");
                            put("experimentKey", storedData.getRolloutKey());
                        }
                    });

                    serviceContainer.getLoggerService().log(LogLevelEnum.DEBUG, "EXPERIMENTS_EVALUATION_WHEN_ROLLOUT_PASSED", new HashMap<String, Object>() {
                        {
                            put("userId", context.getId());
                        }
                    });

                    // network calls for holdouts that are newly added in settings and are not present in storage
                    if (feature != null) {
                        List<Integer> updatedNotInHoldoutIds = HoldoutUtil.sendNetworkCallsForNotInHoldouts(serviceContainer, feature, context, storedData, storageService);
                        if (updatedNotInHoldoutIds != null) {
                            for(Integer id : updatedNotInHoldoutIds) {
                                if(!notInHoldoutIds.contains(id)) notInHoldoutIds.add(id);
                            }
                        }
                    }

                    isFlagEnabled = true;
                    shouldCheckForExperimentsRules = true;
                    Map<String, Object> featureInfo = new HashMap<>();
                    featureInfo.put("rolloutId", storedData.getRolloutId());
                    featureInfo.put("rolloutKey", storedData.getRolloutKey());
                    featureInfo.put("rolloutVariationId", storedData.getRolloutVariationId());
                    evaluatedFeatureMap.put(featureKey, featureInfo);
                    passedRulesInformation.putAll(featureInfo);
                    isStoredDecision = true;
                }
            }
        } catch (Exception e) {
            serviceContainer.getLoggerService().log(LogLevelEnum.ERROR, "ERROR_PARSING_STORED_DATA", new HashMap<String, Object>() {
                {
                    put("err", e.getMessage());
                    putAll(serviceContainer.getDebuggerService().getStandardDebugProps());
                }
            });
        }

        /**
         * if feature is not found, return false
         */
        if (feature == null) {
            // Check if this feature flag is retired (turned OFF)
            final boolean isRetiredFlag = RetiredFlagUtil.isFeatureFlagRetired(
                featureKey, 
                serviceContainer.getSettings()
            );

            // If flag is not in retired flag array, then send to dacdn
            final boolean shouldSendToDacdn = !isRetiredFlag;

            serviceContainer.getLoggerService().log(
                LogLevelEnum.ERROR, 
                "FEATURE_NOT_FOUND", 
                new HashMap<String, Object>() {{
                    put("featureKey", featureKey);
                    putAll(serviceContainer.getDebuggerService().getStandardDebugProps());
                }},
                shouldSendToDacdn
            );
            
            // case: feature not found, send usage tracking event
            if (!isVariationShownFired) {
                if (serviceContainer.getSettings().getIsTrackingUsageEnabled()) {
                    EventArchPayload usagePayload = NetworkUtil.getUsageTrackingPayloadData(
                            serviceContainer,
                            EventEnum.WINGIFY_FE_TRACK_USAGE.getValue(),
                            context
                    );
                    sendUsageTrackingEvent(serviceContainer, context, usagePayload, featureKey);
                }
            }

            return new GetFlag(false, new ArrayList<>(), context.getSessionId(), serviceContainer.getUuid());
        }

        serviceContainer.getSegmentationManager().setContextualData(serviceContainer, feature, context);


        // Parse storedData for holdout evaluation
        Storage storedData = null;
        try {
            String storageMapAsString = WingifyClient.objectMapper.writeValueAsString(storedDataMap);
            storedData = WingifyClient.objectMapper.readValue(storageMapAsString, Storage.class);
        } catch (Exception e) {
            // already logged above
        }

        decision.put("isUserPartOfCampaign", false);
        decision.put("isPartOfHoldout", false);
        decision.put("isHoldoutPresent", false);
        decision.put("holdoutIDs", new ArrayList<>());

        // Check for Holdouts
        List<Holdout> notMatchedHoldouts = new ArrayList<>();
        if (feature != null && !isFlagEnabled) {
            Map<String, Object> holdoutResult = HoldoutUtil.getMatchedHoldouts(serviceContainer, feature, context, storedData);
            List<Holdout> matchedHoldouts = (List<Holdout>) holdoutResult.get("matchedHoldouts");
            notMatchedHoldouts = (List<Holdout>) holdoutResult.get("notMatchedHoldouts");
            List<EventArchPayload> holdoutPayloads = (List<EventArchPayload>) holdoutResult.get("holdoutPayloads");

            decision.put("isPartOfHoldout", matchedHoldouts != null && !matchedHoldouts.isEmpty());
            if ((matchedHoldouts != null && !matchedHoldouts.isEmpty()) || (notMatchedHoldouts != null && !notMatchedHoldouts.isEmpty())) {
                decision.put("isHoldoutPresent", true);
            }

            if (matchedHoldouts != null && !matchedHoldouts.isEmpty()) {
                String qualifiedHoldoutNames = matchedHoldouts.stream().map(Holdout::getName).collect(Collectors.joining(","));
                List<Integer> holdoutIdList = matchedHoldouts.stream().map(Holdout::getId).collect(Collectors.toList());
                decision.put("holdoutIDs", holdoutIdList);
                decision.put("isEnabled", false);

                serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "USER_IN_HOLDOUT_GROUP", new HashMap<String, Object>() {{
                    put("userId", context.getId());
                    put("holdoutNames", qualifiedHoldoutNames);
                    put("featureKey", featureKey);
                }});

                Map<String, Object> holdoutStorageData = new HashMap<>();
                holdoutStorageData.put("featureKey", featureKey);
                holdoutStorageData.put("userId", context.getId());
                holdoutStorageData.put("isInHoldoutId", holdoutIdList);
                holdoutStorageData.put("notInHoldoutId", notMatchedHoldouts.stream().map(Holdout::getId).collect(Collectors.toList()));
                new StorageDecorator().setDataInStorage(holdoutStorageData, storageService, serviceContainer);

                serviceContainer.getHooksManager().set(decision);
                serviceContainer.getHooksManager().execute(serviceContainer.getHooksManager().get());

                if (holdoutPayloads != null && !holdoutPayloads.isEmpty()) {
                    // set isVariationShownFired to true as we are sending impression for holdout - user in holdout
                    isVariationShownFired = true;
                    if (serviceContainer.getSettingsManager().isGatewayServiceProvided) {
                        for (EventArchPayload payload : holdoutPayloads) {
                            sendImpressionForVariationShown(serviceContainer, 
                                payload.getD().getEvent().getProps().getId(), 
                                Integer.parseInt(payload.getD().getEvent().getProps().getVariation()), 
                                context, payload);
                        }
                    } else {
                        batchPayloads.addAll(holdoutPayloads);
                    }
                }

                // Send all collected payloads (including holdouts)
                if (!batchPayloads.isEmpty() && !serviceContainer.getSettingsManager().isGatewayServiceProvided) {
                    sendImpressionForVariationShownInBatch(batchPayloads, serviceContainer);
                }

                return new GetFlag(false, new ArrayList<>(), context.getSessionId(), serviceContainer.getUuid());
            } else {
                serviceContainer.getLoggerService().log(LogLevelEnum.INFO, "USER_NOT_EXCLUDED_DUE_TO_HOLDOUT", new HashMap<String, Object>() {{
                    put("featureKey", featureKey);
                    put("userId", context.getId());
                }});
                
                if (notMatchedHoldouts != null) {
                    for(Holdout nmHoldout : notMatchedHoldouts) {
                        if(!notInHoldoutIds.contains(nmHoldout.getId())) notInHoldoutIds.add(nmHoldout.getId());
                    }
                }

                if (holdoutPayloads != null && !holdoutPayloads.isEmpty()) {
                    // set isVariationShownFired to true as we are sending impression for holdout - not in holdout
                    isVariationShownFired = true;
                    if (serviceContainer.getSettingsManager().isGatewayServiceProvided) {
                        for (EventArchPayload payload : holdoutPayloads) {
                            sendImpressionForVariationShown(serviceContainer, 
                                payload.getD().getEvent().getProps().getId(), 
                                Integer.parseInt(payload.getD().getEvent().getProps().getVariation()), 
                                context, payload);
                        }
                    } else {
                        batchPayloads.addAll(holdoutPayloads);
                    }
                }
            }
        }

        /**
         * get all the rollout rules for the feature and evaluate them
         * if any of the rollout rule passes, break the loop and evaluate the traffic
         */
        List<Campaign> rollOutRules = getSpecificRulesBasedOnType(feature, CampaignTypeEnum.ROLLOUT);
        if (!rollOutRules.isEmpty() && !isFlagEnabled){
            List<Campaign> rolloutRulesToEvaluate = new ArrayList<>();
            for (Campaign rule : rollOutRules) {
                Map<String, Object> evaluateRuleResult = RuleEvaluationUtil.evaluateRule(serviceContainer, feature, rule, context, evaluatedFeatureMap, new HashMap<>(), storageService, decision);
                boolean isForceUserApplicable = (Boolean) evaluateRuleResult.get(Constants.KEY_FORCED_USER_CHECK);
                // Combined eligibility from force lists, MEG, and targeting: Force Off skips the rule; Force On applies variation and skips traffic.
                if (isForceUserApplicable) {
                    Variation whitelistedObject = (Variation) evaluateRuleResult.get("whitelistedObject");
                    if (whitelistedObject != null) {
                        // Forced IN: apply rollout experience and skip traffic
                        isFlagEnabled = true;
                        // Use forced variation variables and open the gate for experiment rules
                        variablesToReturn = whitelistedObject.getVariables() != null ? whitelistedObject.getVariables() : new ArrayList<>();
                        shouldCheckForExperimentsRules = true;
                        // Remember which rollout + variation won for this feature
                        Map<String, Object> featureMap = new HashMap<>();
                        featureMap.put("rolloutId", rule.getId());
                        featureMap.put("rolloutKey", rule.getKey());
                        featureMap.put("rolloutVariationId", whitelistedObject.getId());
                        evaluatedFeatureMap.put(featureKey, featureMap);
                        updateIntegrationsDecisionObject(rule, whitelistedObject, passedRulesInformation, decision);

                        // Track variation-shown for this forced rollout (same as Testing force)
                        EventArchPayload whitelistPayload = (EventArchPayload) evaluateRuleResult.get("payload");
                        if (whitelistPayload != null) {
                            isVariationShownFired = true;
                            // Gateway: send now; otherwise queue for batch send
                            if (serviceContainer.getSettingsManager().isGatewayServiceProvided) {
                                sendImpressionForVariationShown(serviceContainer, rule.getId(), whitelistedObject.getId(), context, whitelistPayload);
                            } else {
                                batchPayloads.add(whitelistPayload);
                            }
                        }
                        break;
                    }

                    rolloutRulesToEvaluate.add(rule);
                    Map<String, Object> featureMap = new HashMap<>();
                    featureMap.put("rolloutId", rule.getId());
                    featureMap.put("rolloutKey", rule.getKey());
                    featureMap.put("rolloutVariationId", rule.getVariations().get(0).getId());
                    evaluatedFeatureMap.put(featureKey, featureMap);
                    break;
                }
            }

            // Evaluate the passed rollout rule traffic and get the variation
            if (!rolloutRulesToEvaluate.isEmpty()) {
                Campaign passedRolloutCampaign = rolloutRulesToEvaluate.get(0);
                Variation variation = evaluateTrafficAndGetVariation(serviceContainer, passedRolloutCampaign, context);
                if (variation != null) {
                    isFlagEnabled = true;
                    variablesToReturn = variation.getVariables() != null ? variation.getVariables() : new ArrayList<>();
                    shouldCheckForExperimentsRules = true;
                    updateIntegrationsDecisionObject(passedRolloutCampaign, variation, passedRulesInformation, decision);

                    // Create payload for sending
                    EventArchPayload payload = NetworkUtil.getTrackUserPayloadData(
                            serviceContainer,
                            EventEnum.WINGIFY_VARIATION_SHOWN.getValue(),
                            passedRolloutCampaign.getId(),
                            variation.getId(),
                            context
                    );
                    if (serviceContainer.getSettingsManager().isGatewayServiceProvided && payload != null) {
                        // set isVariationShownFired to true as we are sending impression for rollout
                        isVariationShownFired = true;
                        // Gateway service: send immediately
                        sendImpressionForVariationShown(serviceContainer, passedRolloutCampaign.getId(), variation.getId(), context, payload);
                    } else if (payload != null) {
                        isVariationShownFired = true;
                        // Non-gateway: add to batch
                        batchPayloads.add(payload);
                    }
                }
            }
        } else if (!shouldCheckForExperimentsRules) {
            serviceContainer.getLoggerService().log(LogLevelEnum.DEBUG, "EXPERIMENTS_EVALUATION_WHEN_NO_ROLLOUT_PRESENT", null);
            shouldCheckForExperimentsRules = true;
        }

        /**
         * If any rollout rule passed pre segmentation and traffic evaluation, check for experiment rules
         * If no rollout rule passed, return false
         */
        if (shouldCheckForExperimentsRules) {
            List<Campaign> experimentRulesToEvaluate = new ArrayList<>();
            List<Campaign> experimentRules = getAllExperimentRules(feature);
            Map<Integer, String> megGroupWinnerCampaigns = new HashMap<>();

            for (Campaign rule : experimentRules) {
                // Evaluate the rule here
                Map<String, Object> evaluateRuleResult = RuleEvaluationUtil.evaluateRule(serviceContainer, feature, rule, context, evaluatedFeatureMap, megGroupWinnerCampaigns, storageService, decision);
                boolean preSegmentationResult = (Boolean) evaluateRuleResult.get("preSegmentationResult");
                // If pre-segmentation passes, check if the rule has whitelisted variation or not
                if (preSegmentationResult) {
                    Variation whitelistedObject = (Variation) evaluateRuleResult.get("whitelistedObject");
                    // If whitelisted object is null, add the rule to the list of rules to evaluate
                    if (whitelistedObject == null) {
                        experimentRulesToEvaluate.add(rule);
                    } else {
                        // If whitelisted object is not null, update the decision object and handle payload
                        isFlagEnabled = true;
                        variablesToReturn = whitelistedObject.getVariables() != null ? whitelistedObject.getVariables() : new ArrayList<>();
                        passedRulesInformation.put("experimentId", rule.getId());
                        passedRulesInformation.put("experimentKey", rule.getKey());
                        passedRulesInformation.put("experimentVariationId", whitelistedObject.getId());
                        isStoredDecision = false;
  
                        // Handle whitelisting payload
                        EventArchPayload whitelistPayload = (EventArchPayload) evaluateRuleResult.get("payload");
                        if (whitelistPayload != null) {
                            // set isVariationShownFired to true as we are sending impression for whitelist
                            isVariationShownFired = true;
                            if (serviceContainer.getSettingsManager().isGatewayServiceProvided) {
                                // Gateway service: send immediately
                                sendImpressionForVariationShown(serviceContainer, rule.getId(), whitelistedObject.getId(), context, whitelistPayload);
                            } else {
                                // Non-gateway: add to batch
                                batchPayloads.add(whitelistPayload);
                            }
                        }
                    }
                    break;
                }
            }

            // Evaluate the passed experiment rule traffic and get the variation
            if (!experimentRulesToEvaluate.isEmpty()) {
                Campaign campaign = experimentRulesToEvaluate.get(0);
                Variation variation = evaluateTrafficAndGetVariation(serviceContainer, campaign, context);
                if (variation != null) {
                    isFlagEnabled = true;
                    variablesToReturn = variation.getVariables() != null ? variation.getVariables() : new ArrayList<>();
                    updateIntegrationsDecisionObject(campaign, variation, passedRulesInformation, decision);
                    isStoredDecision = false;

                    // Create payload for sending
                    EventArchPayload payload = NetworkUtil.getTrackUserPayloadData(
                            serviceContainer,
                            EventEnum.WINGIFY_VARIATION_SHOWN.getValue(),
                            campaign.getId(),
                            variation.getId(),
                            context
                    );
                    if (serviceContainer.getSettingsManager().isGatewayServiceProvided && payload != null) {
                        // set isVariationShownFired to true as we are sending impression for experiment
                        isVariationShownFired = true;
                        // Gateway service: send immediately
                        sendImpressionForVariationShown(serviceContainer, campaign.getId(), variation.getId(), context, payload);
                    } else if (payload != null) {
                        // set isVariationShownFired to true as we are sending impression for experiment
                        isVariationShownFired = true;
                        // Non-gateway: add to batch
                        batchPayloads.add(payload);
                    }
                }
            }
        }

        if (isFlagEnabled){
            Map<String, Object> storageMap = new HashMap<>();
            storageMap.put("featureKey", feature.getKey());
            storageMap.put("userId", context.getId());
            storageMap.putAll(passedRulesInformation);
            storageMap.put("notInHoldoutId", notInHoldoutIds);
            new StorageDecorator().setDataInStorage(storageMap, storageService, serviceContainer);
            
            // Set isUserPartOfCampaign to true as a rule evaluated successfully
            decision.put("isUserPartOfCampaign", true);
        } else {
            // Write notInHoldoutIds even if flag is not enabled (Holdout Tracking Catch-up Bug)
            Map<String, Object> storageMap = new HashMap<>();
            storageMap.put("featureKey", feature.getKey());
            storageMap.put("userId", context.getId());
            storageMap.put("notInHoldoutId", notInHoldoutIds);
            new StorageDecorator().setDataInStorage(storageMap, storageService, serviceContainer);
        }

        // Execute the integrations
        if (!isStoredDecision) {
            serviceContainer.getHooksManager().set(decision);
            serviceContainer.getHooksManager().execute(serviceContainer.getHooksManager().get());
        }

        // if debugger is enabled, update the debug event props
        if (feature.getIsDebuggerEnabled()) {
            _updateDebugEventProps(serviceContainer, decision);
            DebuggerServiceUtil.sendDebugEventToWingify(serviceContainer.getSettingsManager(), serviceContainer.getDebuggerService().getDebugEventProps(DebuggerCategoryEnum.DECISION.getValue()));
        }

        /**
         * If the feature has an impact campaign, send an impression for the variation shown
         * If flag enabled - variation 2, else - variation 1
         */
        if (feature.getImpactCampaign() != null && feature.getImpactCampaign().getCampaignId() != null && !feature.getImpactCampaign().getCampaignId().toString().isEmpty()){
            final boolean finalIsFlagEnabled = isFlagEnabled;
            serviceContainer.getLoggerService().log(LogLevelEnum.DEBUG, "IMPACT_ANALYSIS", new HashMap<String, Object>() {
                {
                    put("userId", context.getId());
                    put("featureKey", featureKey);
                    put("status", finalIsFlagEnabled ? "enabled": "disabled");
                }
            });

            // impact counts every evaluated user, including those who fail targeting, so reports need the attribute values either way
            attachCustomAttributesForPostSegmentation(context);

            // Create payload for impact campaign
            EventArchPayload impactPayload = NetworkUtil.getTrackUserPayloadData(
                    serviceContainer,
                    EventEnum.WINGIFY_VARIATION_SHOWN.getValue(),
                    feature.getImpactCampaign().getCampaignId(),
                    isFlagEnabled ? 2 : 1,
                    context
            );
            if (serviceContainer.getSettingsManager().isGatewayServiceProvided && impactPayload != null) {
                // set isVariationShownFired to true as we are sending impression for impact campaign
                isVariationShownFired = true;
                // Gateway service: send immediately
                sendImpressionForVariationShown(
                        serviceContainer,
                        feature.getImpactCampaign().getCampaignId(),
                        isFlagEnabled ? 2 : 1,
                        context,
                        impactPayload
                );
            } else if (impactPayload != null) {
                // set isVariationShownFired to true as we are sending impression for impact campaign
                isVariationShownFired = true;
                // Non-gateway: add to batch
                batchPayloads.add(impactPayload);
            }
        }

        // Send all collected payloads in a single batch request
        if (!batchPayloads.isEmpty() && !serviceContainer.getSettingsManager().isGatewayServiceProvided) {
            sendImpressionForVariationShownInBatch(batchPayloads, serviceContainer);
        }

        // case: final fallback - send usage tracking if no primary variationShown event was dispatched during the evaluation
        if (!isVariationShownFired) {
            if (serviceContainer.getSettings().getIsTrackingUsageEnabled()) {
                EventArchPayload usagePayload = NetworkUtil.getUsageTrackingPayloadData(
                        serviceContainer,
                        EventEnum.WINGIFY_FE_TRACK_USAGE.getValue(),
                        context
                );
                sendUsageTrackingEvent(serviceContainer, context, usagePayload, featureKey);
            }
        }

        return new GetFlag(isFlagEnabled, variablesToReturn, context.getSessionId(), serviceContainer.getUuid());
    }

    /**
     * This method is used to update the integrations decision object with the campaign and variation details.
     * @param campaign  CampaignModel object containing the campaign details.
     * @param variation  VariationModel object containing the variation details.
     * @param passedRulesInformation  Map containing the information of the passed rules.
     * @param decision  Map containing the decision object.
     */
    private static void updateIntegrationsDecisionObject(Campaign campaign, Variation variation, Map<String, Object> passedRulesInformation, Map<String, Object> decision) {
        if (Objects.equals(campaign.getType(), CampaignTypeEnum.ROLLOUT.getValue())) {
            passedRulesInformation.put("rolloutId", campaign.getId());
            passedRulesInformation.put("rolloutKey", campaign.getKey());
            passedRulesInformation.put("rolloutVariationId", variation.getId());
        } else {
            passedRulesInformation.put("experimentId", campaign.getId());
            passedRulesInformation.put("experimentKey", campaign.getKey());
            passedRulesInformation.put("experimentVariationId", variation.getId());
        }
        decision.putAll(passedRulesInformation);
    }

    /**
     * This method is used to update the debug event props with the decision keys.
     * @param serviceContainer  ServiceContainer object containing the debugger service.
     * @param decision  Map containing the decision object.
     */
    private static void _updateDebugEventProps(ServiceContainer serviceContainer, Map<String,Object> decision) {
        Map<String, Object> decisionKeys = DebuggerServiceUtil.extractDecisionKeys(decision);
        String featureKey = decision.get("featureKey").toString();
        String message = "Flag decision given for feature:" + decision.get("featureKey") + ".";
        if (decision.get("rolloutKey") != null && !decision.get("rolloutKey").toString().isEmpty() && decision.get("rolloutVariationId") != null && !decision.get("rolloutVariationId").toString().isEmpty()) {
            String rolloutKey = decision.get("rolloutKey").toString();
            // Split rollout key to extract just the rollout part (remove featureKey_ prefix)
            if (rolloutKey.startsWith(featureKey + "_")) {
                rolloutKey = rolloutKey.substring(featureKey.length() + 1);
            }
            message += " Got Rollout:" + rolloutKey + "." + " Rollout variation id:" + decision.get("rolloutVariationId") + ".";
        }
        if (decision.get("experimentKey") != null && !decision.get("experimentKey").toString().isEmpty() && decision.get("experimentVariationId") != null && !decision.get("experimentVariationId").toString().isEmpty()) {
            String experimentKey = decision.get("experimentKey").toString();
            // Split experiment key to extract just the experiment part (remove featureKey_ prefix)
            if (experimentKey.startsWith(featureKey + "_")) {
                experimentKey = experimentKey.substring(featureKey.length() + 1);
            }
            message += " Got Experiment:" + experimentKey + "." + " Experiment variation id:" + decision.get("experimentVariationId") + ".";
        }
        decisionKeys.put("msg", message);
        decisionKeys.put("msg_t", Constants.FLAG_DECISION);
        decisionKeys.put("lt", LogLevelEnum.INFO.toString());
        serviceContainer.getDebuggerService().addCategoryDebugProps(DebuggerCategoryEnum.DECISION.getValue(), decisionKeys);
    }
}