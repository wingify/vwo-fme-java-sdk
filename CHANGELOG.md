# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.85.0] - 2026-12-10

### Added

- Added `setCustomAttributes` on the user context. Campaign, feature, and holdout segments can target them with the `custom_attribute` operator, using the same operators as custom variables. When campaign pre-segmentation passes, the campaign has no segment, or the user is forced to a variation, every custom attribute is included on the variation-shown event. Holdout impressions include every custom attribute for both in holdout and not in holdout. Impact analysis impressions include every custom attribute for both Flag On and Flag Off. If the same key is also in custom variables, that value is sent.
- Added `setPostSegmentationVariables` on the user context to send chosen keys as visitor properties on the variation-shown event, so Wingify reports can be segmented on those values.

  ```java
  import com.wingify.Wingify;
  import com.wingify.models.user.WingifyUserContext;
  import com.wingify.models.user.GetFlag;
  import com.wingify.models.user.WingifyInitOptions;
  import java.util.Arrays;
  import java.util.HashMap;
  import java.util.Map;

  WingifyInitOptions options = new WingifyInitOptions();
  options.setAccountId(123456);
  options.setSdkKey("32-alpha-numeric-sdk-key");

  Wingify client = Wingify.init(options);

  WingifyUserContext context = new WingifyUserContext();
  context.setId("user-123");

  // Custom variables for targeting with the custom_variable operator
  Map<String, Object> customVariables = new HashMap<>();
  customVariables.put("age", 25);
  context.setCustomVariables(customVariables);

  // Custom attributes for targeting with the custom_attribute operator,
  // sent on the variation-shown event once the user qualifies
  Map<String, Object> customAttributes = new HashMap<>();
  customAttributes.put("plan", "gold");
  context.setCustomAttributes(customAttributes);

  // Custom variable keys to also send on the variation-shown event
  context.setPostSegmentationVariables(Arrays.asList("age"));

  GetFlag flag = client.getFlag("feature-key", context);
  ```

## [1.80.0] - 2026-11-10

### Added

- Added retiring flags support: suppress sending `FEATURE_NOT_FOUND` and `EVENT_NOT_FOUND` debug events to DaCDN for intentionally retired flags and their events.

## [1.75.0] - 2026-12-09

### Added

- Event batching is now on by default (100 events or 3 seconds, whichever comes first). Set `isBatchingDisabled` to `true` to send each event immediately. Batching stays off when a gateway service is configured.
- Added `shutdown()` to stop settings polling, release the batch queue, and flush queued events (retrying up to 3 times, waiting 1s then 2s). Events tracked during shutdown are sent immediately. If every attempt fails, `SHUTDOWN_FLUSH_FAILED` is logged. A second call is a no-op.
- `flushEvents()` now flushes the live batch queue, including events added while it is sending, and waits for the send to finish.

### Changed

- Default `requestTimeInterval` is 3 seconds (was 600). Call `shutdown()` or `flushEvents()` before process exit so queued events are not lost.
- Failed batches are put back at the front of the queue. HTTP 413 is logged as `CONFIG_BATCH_EVENT_LIMIT_EXCEEDED` and then retried as smaller flushes.
- `flushCallback` is invoked once per batch with the final result.
- `eventsPerRequest` outside 1-5000 falls back to the default of 100 with an error log.
- The `eb` usage stat is now reported whenever the batch queue is started (including default batching), and not when batching is disabled or a gateway is configured.
- HTTP 2xx responses are treated as success. HTTP 400 response bodies are drained so connections can be reused. The network thread pool logs a warning when it drops a task because its queue is full.

## [1.70.0] - 2026-09-18

### Added

- Added Force Users support for Rollout and Personalize rules. Users forced on receive the rule experience regardless of audience targeting or traffic percentage. Rollout Force Off hard-excludes users from that rollout (no audience/traffic fallback), matching dashboard "Users who don't get this experience". Personalize supports Force On only.

## [1.65.0] - 2026-09-10

### Added

- Enhanced `vwo_sdkUsageStats` event payload with `settingsFetchTime`, `sdkInitTime`, and `initConfig` (the SDK initialization options) for better observability into SDK initialization.

### Changed

- `vwo_fmeSdkInit` event payload now only includes `{ isSDKInitialized: true }`; timings moved to usage stats.

## [1.62.0] - 2026-08-30

### Added

- **Internal events gating and sampling** for `vwo_fmeSdkInit`, `vwo_sdkUsageStats`, and `vwo_sdkDebug` to reduce internal event volume.

## [1.60.0] - 2026-06-29

### Added

- Web testing pre-segmentation: `campaignVariation` rules and `VWOContext.setPlatformVariables()` / `webTestingCampaigns` (from frontend → server; SDK does not read cookies). See README.

  ```java
  import com.wingify.Wingify;
  import com.wingify.models.user.WingifyUserContext;
  import com.wingify.models.user.GetFlag;
  import com.wingify.models.user.WingifyInitOptions;
  import java.util.HashMap;
  import java.util.Map;

  WingifyInitOptions options = new WingifyInitOptions();
  options.setAccountId(123456);
  options.setSdkKey("32-alpha-numeric-sdk-key");

  Wingify client = Wingify.init(options);

  WingifyUserContext context = new WingifyUserContext();
  context.setId("user-123");

  // Pass web testing campaigns from frontend to SDK
  Map<String, Object> platformVariables = new HashMap<>();
  // Can be a JSON string or a Map<String, String>
  platformVariables.put("webTestingCampaigns", "{\"122\": \"4\"}"); 
  context.setPlatformVariables(platformVariables);

  GetFlag flag = client.getFlag("feature-key", context);
  ```

## [1.55.0] - 2026-06-26

### Added

- Added user tracking support: sends a `vwo_feTrackUsage` event when user tracking is enabled for the account and no variation-shown impression was dispatched for the evaluation.

## [1.50.0] - 2026-06-29

This release introduces **Wingify** as the primary SDK branding and package namespace, while keeping existing **VWO** integrations fully supported.

### Added

- **Wingify public API** — use `Wingify`, `WingifyInitOptions`, and `WingifyUserContext` from the `com.wingify` package as the recommended entry point for new integrations.

  ```java
  import com.wingify.Wingify;
  import com.wingify.models.user.WingifyUserContext;
  import com.wingify.models.user.WingifyInitOptions;
  import com.wingify.models.user.GetFlag;

  WingifyInitOptions options = new WingifyInitOptions();
  options.setAccountId(123456);
  options.setSdkKey("32-alpha-numeric-sdk-key");

  Wingify client = Wingify.init(options);

  WingifyUserContext context = new WingifyUserContext();
  context.setId("user-123");

  GetFlag flag = client.getFlag("feature-key", context);
  ```

### Changed

- The SDK implementation now lives under the `com.wingify` package.
- Log messages and documentation have been updated to reflect Wingify branding.
- **No breaking changes for existing integrations** — server event names, payload keys, and runtime behavior remain compatible with the VWO platform.

### Deprecated

The following **VWO** classes in `com.vwo` are deprecated but **continue to work without modification**:

| Deprecated (still supported) | Use instead |
|---|---|
| `com.vwo.VWO` | `com.wingify.Wingify` |
| `com.vwo.models.user.VWOInitOptions` | `com.wingify.models.user.WingifyInitOptions` |
| `com.vwo.models.user.VWOContext` | `com.wingify.models.user.WingifyUserContext` |
| `com.vwo.interfaces.logger.LogTransport` | `com.wingify.interfaces.logger.LogTransport` |
| `com.vwo.packages.logger.enums.LogLevelEnum` | `com.wingify.packages.logger.enums.LogLevelEnum` |
| `com.vwo.interfaces.integration.IntegrationCallback` | `com.wingify.interfaces.integration.IntegrationCallback` |
| `com.vwo.packages.storage.Connector` | `com.wingify.packages.storage.Connector` |

Existing code does not need to change immediately. We recommend adopting the Wingify API for new projects and migrating when convenient:

```java
// Still supported — no action required today
import com.vwo.VWO;
import com.vwo.models.user.VWOContext;
import com.vwo.models.user.VWOInitOptions;

VWOInitOptions options = new VWOInitOptions();
options.setAccountId(123456);
options.setSdkKey("32-alpha-numeric-sdk-key");

VWO client = VWO.init(options);

VWOContext context = new VWOContext();
context.setId("user-123");

client.getFlag("feature-key", context);
```

**Migration tip:** Replace `VWO` → `Wingify`, `VWOInitOptions` → `WingifyInitOptions`, and `VWOContext` → `WingifyUserContext`, and update imports from `com.vwo.*` to `com.wingify.*`. Method signatures and SDK behavior are unchanged.

## [1.21.0] - 2026-03-24

### Added

- Added support for holdout groups to exclude users from features based on segmentation and traffic allocation.

## [1.20.0] - 2026-03-03

### Added

- Added support for custom bucketing seed on the `VWOContext` so that bucketing can be driven by a caller-provided seed instead of the raw `userId`, with automatic fallback to `userId` when the seed is not set.

  Example usage:

  ```java
  import com.vwo.VWO;
  import com.vwo.models.user.VWOContext;
  import com.vwo.models.user.GetFlag;
  import com.vwo.models.user.VWOInitOptions;
  import java.util.HashMap;
  import java.util.Map;

  VWOInitOptions options = new VWOInitOptions();
  options.setAccountId(123456);
  options.setSdkKey("32-alpha-numeric-sdk-key");

  VWO vwoClient = VWO.init(options);

  // Use custom bucketing seed so different userIds can share bucketing
  VWOContext context = new VWOContext();
  context.setId("user-123");
  context.setBucketingSeed("shared-seed-1");

  GetFlag flag = vwoClient.getFlag("feature-key", context);

  // If bucketingSeed is invalid (non-string, empty or whitespace-only),
  // the SDK logs INVALID_PARAM for bucketingSeed and falls back to userId.
  ```

## [1.19.0] - 2026-02-18
### Added

- Added session management capabilities to enable integration with VWO's web client testing campaigns. The SDK now automatically generates and manages session IDs to connect server-side feature flag decisions with client-side user sessions.

  Example usage:

  ```java
  import com.vwo.VWO;
  import com.vwo.models.user.VWOContext;
  import com.vwo.models.user.GetFlag;
  import com.vwo.models.user.VWOInitOptions;
  import java.util.HashMap;
  import java.util.Map;

  // Initialize VWO client
  VWOInitOptions options = new VWOInitOptions();
  options.setAccountId(123456);
  options.setSdkKey("32-alpha-numeric-sdk-key");
  
  VWO vwoClient = VWO.init(options);

  // Session ID is automatically generated if not provided
  VWOContext context = new VWOContext();
  context.setId("user-123");
  GetFlag flag = vwoClient.getFlag("feature-key", context);

  // Access the session ID to pass to web client for session recording
  Integer sessionId = flag.getSessionId();
  System.out.println("Session ID for web client: " + sessionId);
  ```

  You can also explicitly set a session ID to match web client session

  ```java
  VWOContext context = new VWOContext();
  context.setId("user-123");
  context.setSessionId(1697123456); // Custom session ID matching web client
  GetFlag flag = vwoClient.getFlag("feature-key", context);
  ```

  This enhancement enables seamless integration between server-side feature flag decisions and client-side session recording, allowing for comprehensive user behavior analysis across both server and client environments.

## [1.18.0] - 2026-02-11

### Added

- Added network retry mechanism with exponential backoff for failed network requests
  - Configurable max retries (default: 3)
  - Configurable initial delay (default: 2 seconds)
  - Configurable backoff multiplier (default: 2)
  - Skips retry for 400 Bad Request errors
- Added bounded thread pool for async network operations
  - Configurable max pool size and queue size
  - Uses DiscardPolicy for queue overflow handling
- Added debug event support for network retries to VWO

  ```java
  import com.vwo.VWO;
  import com.vwo.models.user.VWOInitOptions;
  import com.vwo.models.user.RetryConfig;
  import java.util.Map;
  import java.util.HashMap;

  VWOInitOptions vwoInitOptions = new VWOInitOptions();
  vwoInitOptions.setSdkKey("sdk-key");
  vwoInitOptions.setAccountId(123456);

  // Configure Network Retry
  RetryConfig retryConfig = new RetryConfig();
  retryConfig.setShouldRetry(true); // Enable/Disable retries
  retryConfig.setMaxRetries(5);     // Max number of retries
  retryConfig.setInitialDelay(2);   // Initial delay in seconds (default is 2)
  retryConfig.setBackoffMultiplier(2); // Backoff multiplier (default is 2)
  vwoInitOptions.setRetryConfig(retryConfig);

  // Configure Thread Pool for Async Operations
  Map<String, Object> threadPoolConfig = new HashMap<>();
  threadPoolConfig.put("maxPoolSize", 50); // Max threads for network calls
  threadPoolConfig.put("queueSize", 20000); // Max tasks in queue before rejection
  vwoInitOptions.setThreadPoolConfig(threadPoolConfig);

  VWO instance = VWO.init(vwoInitOptions);
  ```

## [1.17.0] - 2026-01-19

### Added

- Implemented impression batching for `getFlag` API to reduce network latency
  - Collects all impression payloads (rollout, experiment, whitelisting, impact campaign) during evaluation
  - Sends all impressions in a single async batch request at the end of `getFlag`
  - Reduces from 3 sequential network calls to 1 batch call
  - Maintains immediate send behavior when gateway service is configured

## [1.16.0] - 2026-01-15

- Added support for redirecting all network calls through a custom proxy URL. This feature allows users to route all SDK network requests (settings, tracking, etc.) through their own proxy server.

```java
VWOInitOptions vwoInitOptions = new VWOInitOptions();

vwoInitOptions.setSdkKey("32-alpha-numeric-sdk-key");
vwoInitOptions.setAccountId(123456);
vwoInitOptions.setProxyUrl("http://custom.proxy.com");

// set aliasing flag in vwoInitOptions
vwoInitOptions.setIsAliasingEnabled(true);
VWO instance = VWO.init(vwoInitOptions);
```

## [1.15.0] - 2025-12-08
### Added

- Sends usage statistics to VWO servers automatically during SDK initialization

## [1.14.0] - 2025-11-24

### Added
- Add support for user aliasing (will work after gateway has been setup)

  ```java
  VWOInitOptions vwoInitOptions = new VWOInitOptions();

  vwoInitOptions.setSdkKey("sdk-key");
  vwoInitOptions.setAccountId(1234);

  // set gateway service
  Map<String, Object> gatewayService = new HashMap<>();
  gatewayService.put("url", "http://custom.gateway.com");
  vwoInitOptions.setGatewayService(gatewayService);

  // set aliasing flag in vwoInitOptions
  vwoInitOptions.setIsAliasingEnabled(true);
  VWO instance = VWO.init(vwoInitOptions);
  ```

  You can also call `setAlias` for a given `userId` and `aliasId`
  
  ```java
  Boolean isAliasSet = instance.setAlias("user-id-1", "alias-id-1");
  ```

## [1.13.0] - 2025-11-17

### Added
- Enhanced Logging capabilities at VWO by sending `vwo_sdkDebug` event with additional debug properties.

## [1.12.0] - 2025-09-01

### Fixed
- Fixed singleton class issue where single service instance was being used across multiple sdk instances.

## [1.11.1] - 2025-08-22

### Changed
- Improved error logging during settings polling for better clarity.

## [1.11.0] - 2025-08-16

### Added
- Added support for sending error logs to VWO server for better debugging.

### Fixed
- Fixed an issue where SDK version was not being read correctly from pom.xml file.

## [1.10.0] - 2025-08-04

### Added

- Added support for sending a one-time initialization event to the server to verify correct SDK setup.

## [1.9.2] - 2025-07-24

### Added

- Added the SDK name and version in the settings call to VWO as query parameters.


## [1.9.1] - 2025-07-07

### Fixed

- Fixed an issue where network calls for event batching were being sent synchronously; they are now sent asynchronously to improve performance and prevent blocking.

## [1.9.0] - 2025-07-02

### Added

- Added support for polling intervals to periodically fetch and update settings:
  - If `pollInterval` is set in options (must be >= 1000 milliseconds), that interval will be used
  - If `pollInterval` is configured in VWO application settings, that will be used
  - If neither is set, defaults to 10 minute polling interval

  Example usage:

  ```java
  VWOInitOptions vwoInitOptions = new VWOInitOptions();
  vwoInitOptions.setPollInterval(60000); // Set the poll interval to 60 seconds

  VWO vwoInstance = VWO.init(vwoInitOptions);
  ```

## [1.8.1] - 2025-05-21

### Added

- Added a feature to track and collect usage statistics related to various SDK features and configurations which can be useful for analytics, and gathering insights into how different features are being utilized by end users.

[1.8.0] - 2025-05-20

### Added
- added new method `updateSettings` to update settings on the vwo client instance.

## [1.7.0] - 2025-05-12

### Added

- Added support for `batchEventData` configuration to optimize network requests by batching multiple events together. This allows you to:

  - Configure `requestTimeInterval` to flush events after a specified time interval
  - Set `eventsPerRequest` to control maximum events per batch
  - Implement `flushCallback` to handle batch processing results
  - Manually trigger event flushing via `flushEvents()` method

  - You can also manually flush events using the `flushEvents()` method:

  ```java
   import com.vwo.VWO;
   import com.vwo.models.user.VWOContext;
   import com.vwo.models.user.GetFlag;
   import com.vwo.models.user.VWOInitOptions;

  FlushInterface flushCallback = new FlushInterface() {
    @Override
    public void onFlush(String error, String events) {
        System.out.println("Flush callback executed");
        // custom implementation here
    }
  };

   // Initialize VWO SDK
   VWOInitOptions vwoInitOptions = new VWOInitOptions();

   // Set SDK Key and Account ID
   vwoInitOptions.setSdkKey("sdk-key");
   vwoInitOptions.setAccountId(123);
   BatchEventData batchEventData = new BatchEventData();
   batchEventData.setEventsPerRequest(100);   // Send up to 100 events per request
   batchEventData.setRequestTimeInterval(60); // Flush events every 60 seconds
   batchEventData.setFlushCallback(flushCallback);

   // create VWO instance with the vwoInitOptions
   VWO vwoInstance = VWO.init(vwoInitOptions);

  ```
- You can also manually flush events using the `flushEvents()` method:
```java
  vwoInstance.flushEvents();
```

[1.6.0] - 2025-05-07

### Added

- Support for `Map` in `setAttribute` method to send multiple attributes data.
- Added support to add multiple `transports` in logger.

## [1.5.0] - 2025-03-19

### Changes

- changed uuid generation logic in `UUIDUtils` to generate similar uuid for a user across all vwo sdks.

[1.4.0] - 2024-12-20

### Added

- added support to use salt for bucketing if provided in the rule.

[1.3.0] - 2024-11-22

### Added

- Added support for Personalise rules within `Mutually Exclusive Groups`.

[1.2.0] - 2024-06-17

### Fixed

- Fixed segmentation evaluator issues where `contains` and `Greater than equal to` operator were not working as expected.
- Added unit test cases for the segmentation evaluator and decision maker

`[1.1.0] - 2024-06-07

### Fixed

Send event properties as third param in trackEvent() call`

[1.0.0] - 2024-05-31

### Added

- First release of VWO Feature Management and Experimentation capabilities.

  ```java
  import com.vwo.VWO;
  import com.vwo.models.user.VWOContext;
  import com.vwo.models.user.GetFlag;
  import com.vwo.models.user.VWOInitOptions;

  // Initialize VWO SDK
  VWOInitOptions vwoInitOptions = new VWOInitOptions();

  // Set SDK Key and Account ID
  vwoInitOptions.setSdkKey("sdk-key");
  vwoInitOptions.setAccountId(123);

  // create VWO instance with the vwoInitOptions
  VWO vwoInstance = VWO.init(vwoInitOptions);

  // Create VWOContext object
  VWOContext userContext = new VWOContext();
  // Set User ID
  userContext.setId("user-id");

  // Get the GetFlag object for the feature key and context
  GetFlag getFlag = vwoInstance.getFlag("feature-key", userContext);
  // Get the flag value
  Boolean isFlagEnabled = getFlag.isEnabled();

  // Get the variable value for the given variable key and default value
  Object variableValue = getFlag.getVariable("stringVar", "default-value");

  // Track the event for the given event name and context
  Map<String, Boolean> trackResponse = vwoInstance.trackEvent("event-name", userContext);

  // send attributes data
  vwoInstance.setAttribute("key", "value", userContext);
  ```

- **Storage**

  ```java
  import com.vwo.packages.storage.Connector;
  import java.util.HashMap;
  import java.util.Map;
  public class StorageTest extends Connector {

  private final Map<String, Map<String, Object>> storage = new HashMap<>();

    @Override
    public void set(Map<String, Object> data) throws Exception {
        String key = data.get("featureKey") + "_" + data.get("userId");

        // Create a map to store the data
        Map<String, Object> value = new HashMap<>();
        value.put("rolloutKey", data.get("rolloutKey"));
        value.put("rolloutVariationId", data.get("rolloutVariationId"));
        value.put("experimentKey", data.get("experimentKey"));
        value.put("experimentVariationId", data.get("experimentVariationId"));

        // Store the value in the storage
        storage.put(key, value);
    }

    @Override
    public Object get(String featureKey, String userId) throws Exception {
        String key = featureKey + "_" + userId;

        // Check if the key exists in the storage
        if (storage.containsKey(key)) {
            return storage.get(key);
        }
        return null;
    }
  }
  ```

- **Log messages**

  ```java
  Map<String, Object> logger = new HashMap<>();
  logger.put("level", "INFO");
  logger.put("prefix", "VWO");

  VWOInitOptions vwoInitOptions = new VWOInitOptions();

  vwInitOptions.setSdkKey("sdk-key");
  vwInitOptions.setAccountId(1234);
  vwoInitOptions.setLogger(logger);
  ```

- **Error handling**

  - Gracefully handle any kind of error - TypeError, NetworkError, etc.

- **Polling support**

  - Provide a way to fetch settings periodically and update the instance to use the latest settings

  ```java
  VWOInitOptions vwoInitOptions = new VWOInitOptions();

  vwInitOptions.setSdkKey("sdk-key");
  vwInitOptions.setAccountId(1234);
  vwInitOptions.setPollInterval(60);
  ```
