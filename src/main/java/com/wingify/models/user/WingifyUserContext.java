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
package com.wingify.models.user;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.wingify.utils.FunctionUtil.generateSessionId;

public class WingifyUserContext {
    private String id;
    private String userAgent = "";
    private String ipAddress = "";
    private long sessionId = generateSessionId();
    private Boolean useIdForWeb = false;
    private Map<String, ?> customVariables = new HashMap<>();
    private Map<String, ?> customAttributes = new HashMap<>();
    private List<String> postSegmentationVariables = new ArrayList<>();
    private String bucketingSeed;
    private Map<String, ?> platformVariables = new HashMap<>();

    private Map<String, ?> variationTargetingVariables = new HashMap<>();

    private GatewayService _wingify;

    public long getSessionId() {
        return sessionId;
    }

    public void setSessionId(long sessionId) {
        this.sessionId = sessionId;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public String getIpAddress() {
        return ipAddress;
    }

    public void setIpAddress(String ipAddress) {
        this.ipAddress = ipAddress;
    }

    public Map<String, ?> getCustomVariables() {
        return customVariables;
    }

    public void setCustomVariables(Map<String, ?> customVariables) {
        this.customVariables = customVariables;
    }

    /**
     * Returns the custom attributes used by the {@code custom_attribute} segmentation operator.
     *
     * @return Map of custom attribute keys to their values.
     */
    public Map<String, ?> getCustomAttributes() {
        return customAttributes;
    }

    /**
     * Sets the custom attributes targeted by the {@code custom_attribute} segmentation operator.
     *
     * @param customAttributes Map of custom attribute keys to their values.
     */
    public void setCustomAttributes(Map<String, ?> customAttributes) {
        this.customAttributes = customAttributes;
    }

    /**
     * Returns the keys that are sent as visitor properties on the variation shown event,
     * which lets VWO reports be segmented on those values after the impression is recorded.
     *
     * @return List of keys registered for post-segmentation.
     */
    public List<String> getPostSegmentationVariables() {
        return postSegmentationVariables;
    }

    /**
     * Sets the keys that should be sent as visitor properties on the variation shown event.
     * Values are resolved from custom variables first and then from custom attributes.
     *
     * @param postSegmentationVariables List of keys to register for post-segmentation.
     */
    public void setPostSegmentationVariables(List<String> postSegmentationVariables) {
        this.postSegmentationVariables = postSegmentationVariables;
    }

    public Map<String, ?> getVariationTargetingVariables() {
        return variationTargetingVariables;
    }

    public void setVariationTargetingVariables(Map<String, ?> variationTargetingVariables) {
        this.variationTargetingVariables = variationTargetingVariables;
    }

    public GatewayService getWingify() {
        return _wingify;
    }

    public void setWingify(GatewayService wingify) {
        this._wingify = wingify;
    }

    public Boolean isUseIdForWeb() {
        return useIdForWeb;
    }

    public void setUseIdForWeb(Boolean useIdForWeb) {
        this.useIdForWeb = useIdForWeb;
    }

    public String getBucketingSeed() {
        return bucketingSeed;
    }

    public void setBucketingSeed(String bucketingSeed) {
        this.bucketingSeed = bucketingSeed;
    }
    public Map<String, ?> getPlatformVariables() {
        return platformVariables;
    }

    public void setPlatformVariables(Map<String, ?> platformVariables) {
        this.platformVariables = platformVariables;
    }
}
