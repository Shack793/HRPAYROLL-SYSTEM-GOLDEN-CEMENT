<?php

namespace Tests\Unit;

use App\Models\User;
use App\Services\WorkAreaNetwork;
use Tests\TestCase;

class WorkAreaNetworkTest extends TestCase
{
    public function test_employee_attendance_network_exemption_allows_any_ip(): void
    {
        $user = new User(['face_any_network' => true]);

        self::assertTrue(WorkAreaNetwork::allowedFrom('203.0.113.42', $user));
    }

    public function test_employee_break_network_exemption_allows_breaks_anywhere(): void
    {
        $user = new User(['break_any_network' => true]);

        self::assertTrue(WorkAreaNetwork::breaksAllowedAnywhere($user));
    }
}
