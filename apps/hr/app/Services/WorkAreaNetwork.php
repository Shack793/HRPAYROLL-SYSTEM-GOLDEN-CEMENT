<?php

namespace App\Services;

use App\Models\IpRestriction;
use App\Models\User;

class WorkAreaNetwork
{
    public static function isEnabled(): bool
    {
        return in_array((string) (settings()['ipRestrictionEnabled'] ?? '0'), ['1', 'true'], true);
    }

    public static function breaksAllowedAnywhere(?User $user = null): bool
    {
        return (bool) $user?->break_any_network
            || in_array((string) (settings()['breakAnyNetworkEnabled'] ?? '0'), ['1', 'true'], true);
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

    /** Whether the address is inside any configured work-area network. */
    public static function matchesConfiguredNetwork(?string $address): bool
    {
        return $address !== null && IpRestriction::whereIn('created_by', getCompanyAndUsersId())
            ->pluck('ip_address')
            ->contains(fn ($network) => IpNetworkMatcher::contains($network, $address));
    }

    /** Whether the employee has been allowed to clock in from any network. */
    public static function isExempt(?User $user): bool
    {
        return (bool) $user?->face_any_network;
    }

    /** Whether face attendance may be used from this address, including any-network employees. */
    public static function allowedFrom(?string $address, ?User $user = null): bool
    {
        return self::isExempt($user) || ! self::isEnabled() || self::allows($address);
    }
}
