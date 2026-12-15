package io.github.all2next.vpn.modules.subscription.importer

internal fun SubscriptionConverter.toStandardUris(content: String) =
    toStandardUris(LocalSubscriptionContent(SubscriptionTextNormalizer.fragments(content)))

internal fun SubscriptionConverter.toStandardUris(content: LocalSubscriptionContent) =
    inputs(content).map(StructuredInput::export).distinct()

internal fun ClashYamlParser.parseToUris(content: String) = inputs(content)?.map(StructuredInput::export)
