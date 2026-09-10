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

import com.wingify.enums.EventEnum;
import com.wingify.models.BatchEventData;
import com.wingify.models.user.RetryConfig;
import com.wingify.models.user.WingifyInitOptions;
import com.wingify.services.SettingsManager;
import com.wingify.utils.NetworkUtil;
import com.wingify.utils.UsageStatsUtil;
import data.StorageTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for SDK init and usage-stats event payloads.
 *
 * <p>Covers the observability change that keeps {@code vwo_fmeSdkInit} slim
 * and moves timings + {@code initConfig} onto {@code vwo_sdkUsageStats}.</p>
 */
public class SdkInitAndUsageStatsPayloadTest {

    private static final String SDK_KEY = "test-sdk-key";
    private static final Integer ACCOUNT_ID = 12345;
    private static final Integer USAGE_STATS_ACCOUNT_ID = 99999;

    private SettingsManager settingsManager;

    @BeforeEach
    public void setUp() {
        UsageStatsUtil.getInstance().clearUsageStats();

        WingifyInitOptions options = new WingifyInitOptions();
        options.setSdkKey(SDK_KEY);
        options.setAccountId(ACCOUNT_ID);
        // Logger is unused for payload construction when proxy/gateway are absent
        settingsManager = new SettingsManager(options, null);
    }

    @Test
    @DisplayName("SDK init payload should only include isSDKInitialized")
    public void sdkInitPayloadContainsOnlyIsSdkInitialized() {
        Map<String, Object> payload = NetworkUtil.getSdkInitEventPayload(
            settingsManager,
            EventEnum.WINGIFY_SDK_INIT_EVENT.getValue()
        );

        Map<String, Object> data = getEventPropsData(payload);

        assertEquals(true, data.get("isSDKInitialized"));
        assertFalse(data.containsKey("settingsFetchTime"));
        assertFalse(data.containsKey("sdkInitTime"));
        assertFalse(data.containsKey("initConfig"));
        assertEquals(1, data.size());
    }

    @Test
    @DisplayName("Usage stats payload should include timings and initConfig")
    public void usageStatsPayloadContainsTimingsAndInitConfig() {
        WingifyInitOptions initOptions = new WingifyInitOptions();
        initOptions.setSdkKey(SDK_KEY);
        initOptions.setAccountId(ACCOUNT_ID);
        initOptions.setPollInterval(60);
        initOptions.setIsAliasingEnabled(true);
        initOptions.setProxyUrl("https://proxy.example.com");
        initOptions.setStorage(new StorageTest());
        initOptions.setIntegrations(properties -> {});

        Map<String, Object> logger = new HashMap<>();
        logger.put("level", "DEBUG");
        initOptions.setLogger(logger);

        Long settingsFetchTime = 150L;
        Long sdkInitTime = 320L;

        Map<String, Object> payload = NetworkUtil.getUsageStatsPayloadData(
            settingsManager,
            EventEnum.WINGIFY_USAGE_STATS.getValue(),
            USAGE_STATS_ACCOUNT_ID,
            settingsFetchTime,
            sdkInitTime,
            initOptions
        );

        Map<String, Object> data = getEventPropsData(payload);

        assertEquals(settingsFetchTime.intValue(), ((Number) data.get("settingsFetchTime")).intValue());
        assertEquals(sdkInitTime.intValue(), ((Number) data.get("sdkInitTime")).intValue());
        assertFalse(data.containsKey("isSDKInitialized"));

        @SuppressWarnings("unchecked")
        Map<String, Object> initConfig = (Map<String, Object>) data.get("initConfig");
        assertNotNull(initConfig);
        assertEquals(SDK_KEY, initConfig.get("sdkKey"));
        assertEquals(ACCOUNT_ID, ((Number) initConfig.get("accountId")).intValue());
        assertEquals(60, ((Number) initConfig.get("pollInterval")).intValue());
        assertEquals(true, initConfig.get("isAliasingEnabled"));
        assertEquals("https://proxy.example.com", initConfig.get("proxyUrl"));
        // Non-serializable runtime deps are recorded as presence flags
        assertEquals(true, initConfig.get("storage"));
        assertEquals(true, initConfig.get("integrations"));
        assertEquals(false, initConfig.get("networkClientInterface"));
        assertEquals(false, initConfig.get("segmentEvaluator"));
    }

    @Test
    @DisplayName("Usage stats initConfig should flatten retry and batch event config")
    public void usageStatsInitConfigFlattensRetryAndBatchConfig() {
        WingifyInitOptions initOptions = new WingifyInitOptions();
        initOptions.setSdkKey(SDK_KEY);
        initOptions.setAccountId(ACCOUNT_ID);
        initOptions.setRetryConfig(new RetryConfig(true, 3, 100, 2));

        BatchEventData batchEventData = new BatchEventData();
        batchEventData.setEventsPerRequest(50);
        batchEventData.setRequestTimeInterval(10);
        batchEventData.setFlushCallback((error, events) -> {});
        initOptions.setBatchEventData(batchEventData);

        Map<String, Object> payload = NetworkUtil.getUsageStatsPayloadData(
            settingsManager,
            EventEnum.WINGIFY_USAGE_STATS.getValue(),
            USAGE_STATS_ACCOUNT_ID,
            10L,
            20L,
            initOptions
        );

        Map<String, Object> data = getEventPropsData(payload);
        @SuppressWarnings("unchecked")
        Map<String, Object> initConfig = (Map<String, Object>) data.get("initConfig");

        @SuppressWarnings("unchecked")
        Map<String, Object> retryConfig = (Map<String, Object>) initConfig.get("retryConfig");
        assertNotNull(retryConfig);
        assertEquals(true, retryConfig.get("shouldRetry"));
        assertEquals(3, ((Number) retryConfig.get("maxRetries")).intValue());
        assertEquals(100, ((Number) retryConfig.get("initialDelay")).intValue());
        assertEquals(2, ((Number) retryConfig.get("backoffMultiplier")).intValue());

        @SuppressWarnings("unchecked")
        Map<String, Object> batchConfig = (Map<String, Object>) initConfig.get("batchEventData");
        assertNotNull(batchConfig);
        assertEquals(50, ((Number) batchConfig.get("eventsPerRequest")).intValue());
        assertEquals(10, ((Number) batchConfig.get("requestTimeInterval")).intValue());
        assertEquals(true, batchConfig.get("flushCallback"));
    }

    @Test
    @DisplayName("Usage stats query params should include sdk key in env")
    public void usageStatsQueryParamsIncludeSdkKeyInEnv() {
        Map<String, String> queryParams = NetworkUtil.getEventsBaseProperties(
            settingsManager,
            EventEnum.WINGIFY_USAGE_STATS.getValue(),
            null,
            null,
            USAGE_STATS_ACCOUNT_ID
        );

        assertEquals(EventEnum.WINGIFY_USAGE_STATS.getValue(), queryParams.get("en"));
        assertEquals(USAGE_STATS_ACCOUNT_ID.toString(), queryParams.get("a"));
        assertEquals(SDK_KEY, queryParams.get("env"));
        assertEquals("FS", queryParams.get("p"));
    }

    @Test
    @DisplayName("Usage stats payload should omit null timings and null initConfig")
    public void usageStatsPayloadOmitsNullTimingsAndInitConfig() {
        Map<String, Object> payload = NetworkUtil.getUsageStatsPayloadData(
            settingsManager,
            EventEnum.WINGIFY_USAGE_STATS.getValue(),
            USAGE_STATS_ACCOUNT_ID,
            null,
            null,
            null
        );

        // removeNullValues drops null nested values, so data itself may be absent or empty
        Map<String, Object> props = getEventProps(payload);
        Object data = props.get("data");
        if (data == null) {
            assertNull(data);
            return;
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> dataMap = (Map<String, Object>) data;
        assertFalse(dataMap.containsKey("settingsFetchTime"));
        assertFalse(dataMap.containsKey("sdkInitTime"));
        assertFalse(dataMap.containsKey("initConfig"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getEventProps(Map<String, Object> payload) {
        assertNotNull(payload);
        Map<String, Object> d = (Map<String, Object>) payload.get("d");
        assertNotNull(d);
        Map<String, Object> event = (Map<String, Object>) d.get("event");
        assertNotNull(event);
        Map<String, Object> props = (Map<String, Object>) event.get("props");
        assertNotNull(props);
        return props;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getEventPropsData(Map<String, Object> payload) {
        Map<String, Object> props = getEventProps(payload);
        Map<String, Object> data = (Map<String, Object>) props.get("data");
        assertNotNull(data);
        return data;
    }
}
