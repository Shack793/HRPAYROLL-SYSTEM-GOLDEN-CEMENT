<?php

namespace Tests;

use App\Http\Middleware\CheckInstallation;
use Illuminate\Foundation\Testing\TestCase as BaseTestCase;

abstract class TestCase extends BaseTestCase
{
    protected function setUp(): void
    {
        parent::setUp();

        // Tests must not depend on the machine state: neither on a built front end
        // (public/build/manifest.json) nor on the storage/installed marker file.
        $this->withoutVite();
        $this->withoutMiddleware(CheckInstallation::class);
        config(['services.keycloak.client_id' => null]);
    }
}
