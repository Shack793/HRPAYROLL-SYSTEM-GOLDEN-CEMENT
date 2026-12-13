<?php

namespace App\Services;

use App\Models\IpRestriction;

class WorkAreaNetwork
{
    public static function isEnabled(): bool
    {
        return in_array((string) (settings()['ipRestrictionEnabled'] ?? '0'), ['1', 'true'], true);
    }

    public static function allows(?string $address): bool
    {
        if (! $address || ! self::isEnabled()) {
            return false;
        }

        return IpRestriction::whereIn('created_by', getCompanyAndUsersId())
            ->pluck('ip_address')
            ->contains(fn ($network) => IpNetworkMatcher::contains($network, $address));
    }
}
