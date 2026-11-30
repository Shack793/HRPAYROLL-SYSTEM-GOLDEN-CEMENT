<?php

namespace App\Http\Controllers;

use App\Services\PortalRouter;
use Illuminate\Http\RedirectResponse;
use Illuminate\Http\Request;

class HomeController extends Controller
{
    /**
     * Straight to the person's work: no module chooser.
     */
    public function __invoke(Request $request): RedirectResponse
    {
        return PortalRouter::redirectFor($request);
    }
}
