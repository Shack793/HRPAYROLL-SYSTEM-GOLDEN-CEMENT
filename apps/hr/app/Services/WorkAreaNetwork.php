<?php

namespace App\Services;

use App\Models\IpRestriction;

class WorkAreaNetwork
{
    public static function isEnabled(): bool
    {
        return in_array((string) (settings()['ipRestrictionEnabled'] ?? '0'), ['1', 'true'], true);
    }

    /** "any" when every network is accepted, "allowlist" when only the saved IPs/CIDRs are. */
    public static function mode(): string
    {
        return self::isEnabled() ? 'allowlist' : 'any';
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

    /** Whether face attendance may be used from this address, including the "any network" mode. */
    public static function allowedFrom(?string $address): bool
    {
        return ! self::isEnabled() || self::allows($address);
    }
}
