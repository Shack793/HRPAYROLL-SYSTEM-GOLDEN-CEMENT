<?php

namespace App\Services;

class IpNetworkMatcher
{
    public static function isValid(string $network): bool
    {
        [$address, $prefix] = array_pad(explode('/', trim($network), 2), 2, null);
        $packedAddress = @inet_pton($address);

        if ($packedAddress === false) {
            return false;
        }

        if ($prefix === null) {
            return true;
        }

        if ($prefix === '' || ! ctype_digit($prefix)) {
            return false;
        }

        return (int) $prefix <= strlen($packedAddress) * 8;
    }

    public static function contains(string $network, string $address): bool
    {
        if (! self::isValid($network)) {
            return false;
        }

        [$networkAddress, $prefix] = array_pad(explode('/', trim($network), 2), 2, null);
        $packedNetwork = inet_pton($networkAddress);
        $packedAddress = @inet_pton($address);

        if ($packedAddress === false || strlen($packedAddress) !== strlen($packedNetwork)) {
            return false;
        }

        $bits = $prefix === null ? strlen($packedNetwork) * 8 : (int) $prefix;
        $fullBytes = intdiv($bits, 8);
        $remainingBits = $bits % 8;

        if (substr($packedNetwork, 0, $fullBytes) !== substr($packedAddress, 0, $fullBytes)) {
            return false;
        }

        if ($remainingBits === 0) {
            return true;
        }

        $mask = (0xff << (8 - $remainingBits)) & 0xff;

        return (ord($packedNetwork[$fullBytes]) & $mask) === (ord($packedAddress[$fullBytes]) & $mask);
    }
}
