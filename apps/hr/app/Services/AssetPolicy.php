<?php

namespace App\Services;

use App\Models\AssetAssignment;
use App\Models\AssetType;

class AssetPolicy
{
    public static function defaultPolicy(): string
    {
        return __('I agree to use this asset only for authorized work, keep it secure, report damage or loss promptly, and return it when requested.');
    }

    public static function defaultChecklist(): array
    {
        return [
            __('I have inspected the asset and its recorded condition.'),
            __('I will use the asset responsibly and only for authorized work.'),
            __('I will protect the asset and promptly report damage, loss, or faults.'),
            __('I will return the asset when requested or when my employment ends.'),
        ];
    }

    public static function forAssetType(?AssetType $assetType): array
    {
        $checklist = array_values(array_filter(
            (array) ($assetType?->policy_checklist ?? []),
            fn ($item) => is_string($item) && trim($item) !== ''
        ));

        return [
            'policy' => trim((string) $assetType?->policy_text) !== ''
                ? $assetType->policy_text
                : self::defaultPolicy(),
            'checklist' => $checklist ?: self::defaultChecklist(),
        ];
    }

    public static function forAssignment(AssetAssignment $assignment): array
    {
        $snapshotChecklist = $assignment->checklist_snapshot;
        $snapshotPolicy = $assignment->policy_snapshot;

        if (is_string($snapshotPolicy) && trim($snapshotPolicy) !== '' && is_array($snapshotChecklist)) {
            return ['policy' => $snapshotPolicy, 'checklist' => array_values($snapshotChecklist)];
        }

        return self::forAssetType($assignment->asset?->assetType);
    }
}
