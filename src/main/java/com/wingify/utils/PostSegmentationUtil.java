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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.wingify.models.user.WingifyUserContext;

public class PostSegmentationUtil {

    /**
     * Registers every custom attribute key on the context so that the keys ride along on the
     * variation shown event. Campaigns call this after the user qualifies. Holdouts call this
     * for every impression, including not in holdout, and impact analysis calls this for both
     * Flag On and Flag Off, so reports can break those counts down.
     *
     * @param context The user context whose post-segmentation keys are updated in place.
     */
    public static void attachCustomAttributesForPostSegmentation(WingifyUserContext context) {
        // if the context is null or the custom attributes are null or empty, return.
        if (context == null || context.getCustomAttributes() == null || context.getCustomAttributes().isEmpty()) {
            return;
        }
        List<String> postSegmentationVariables = context.getPostSegmentationVariables();
        // if no post segmentation variables are registered, create a new list else copy the existing list.
        List<String> updatedPostSegmentationVariables = postSegmentationVariables == null
                ? new ArrayList<>()
                : new ArrayList<>(postSegmentationVariables);
        // add all the custom attributes to the list.
        for (Map.Entry<String, ?> customAttribute : context.getCustomAttributes().entrySet()) {
            // if the key is not already registered, add it to the list.
            if (!updatedPostSegmentationVariables.contains(customAttribute.getKey())) {
                updatedPostSegmentationVariables.add(customAttribute.getKey());
            }
        }
        // set the updated list of post segmentation variables on the context.
        context.setPostSegmentationVariables(updatedPostSegmentationVariables);
    }
}
