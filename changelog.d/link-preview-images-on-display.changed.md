Received link preview images are no longer downloaded while receiving, in the app, the notification extension or the share extension. Call `MessageScope.resolveLinkPreviewImages` when a message with a preview image is shown; it downloads the missing images and stores their local paths.

  - ABI: breaking (`LinkPreviewImagesResolver` removed; `ResolveLinkPreviewImagesUseCase.invoke` is now `suspend`; `linkPreviewEnabled` removed from `KaliumNSEConfiguration`, `KaliumShareConfiguration` and `ReceivingOptions`).
  - Source: breaking for callers that pass `linkPreviewEnabled` to the extension configurations.
  - Migration: drop the `linkPreviewEnabled` argument from the extension configurations, and request preview images from the UI.
