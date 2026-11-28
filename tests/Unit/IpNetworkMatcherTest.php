<?php

namespace Tests\Unit;

use App\Services\IpNetworkMatcher;
use PHPUnit\Framework\TestCase;

class IpNetworkMatcherTest extends TestCase
{
    public function test_it_matches_ipv4_addresses_in_a_cidr_range(): void
    {
        self::assertTrue(IpNetworkMatcher::contains('192.168.10.0/24', '192.168.10.42'));
        self::assertFalse(IpNetworkMatcher::contains('192.168.10.0/24', '192.168.11.42'));
    }

    public function test_it_matches_ipv6_addresses_in_a_cidr_range(): void
    {
        self::assertTrue(IpNetworkMatcher::contains('2001:db8:abcd::/48', '2001:db8:abcd:1::5'));
        self::assertFalse(IpNetworkMatcher::contains('2001:db8:abcd::/48', '2001:db8:abce::5'));
    }

    public function test_it_accepts_exact_addresses_and_rejects_invalid_networks(): void
    {
        self::assertTrue(IpNetworkMatcher::contains('192.0.2.7', '192.0.2.7'));
        self::assertFalse(IpNetworkMatcher::contains('192.0.2.7', '192.0.2.8'));
        self::assertFalse(IpNetworkMatcher::isValid('192.0.2.0/33'));
        self::assertFalse(IpNetworkMatcher::contains('192.0.2.0/24', '2001:db8::1'));
    }
}
