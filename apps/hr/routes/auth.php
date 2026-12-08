<?php

use App\Http\Controllers\Auth\AuthenticatedSessionController;
use App\Http\Controllers\Auth\BackchannelLogoutController;
use App\Http\Controllers\Auth\KeycloakAuthController;
use App\Http\Controllers\Auth\ConfirmablePasswordController;
use App\Http\Controllers\Auth\EmailVerificationNotificationController;
use App\Http\Controllers\Auth\EmailVerificationPromptController;
use App\Http\Controllers\Auth\NewPasswordController;
use App\Http\Controllers\Auth\PasswordResetLinkController;
use App\Http\Controllers\Auth\PortalAuthController;
use App\Http\Controllers\Auth\RegisteredUserController;
use App\Http\Controllers\Auth\VerifyEmailController;
use Illuminate\Support\Facades\Route;

// Called by Keycloak itself: no session, no CSRF token.
Route::post('sso/keycloak/backchannel-logout', BackchannelLogoutController::class)
    ->withoutMiddleware('web')
    ->name('sso.keycloak.backchannel-logout');

Route::middleware(['guest', 'landing.enabled'])->group(function () {

    // The shared sign-in check runs first: with Keycloak, registering means a distributor sign-up in Finance.
    Route::middleware(['sso.only', 'checksaas'])->group(function () {
        Route::get('register', [RegisteredUserController::class, 'create'])
            ->name('register');
        Route::post('register', [RegisteredUserController::class, 'store']);
    });


    Route::get('login', [AuthenticatedSessionController::class, 'create'])
        ->middleware('sso.only')
        ->name('login');

    Route::get('sso/keycloak/redirect', [KeycloakAuthController::class, 'redirect'])
        ->name('sso.keycloak.redirect');

    Route::get('sso/keycloak/callback', [KeycloakAuthController::class, 'callback'])
        ->name('sso.keycloak.callback');

    Route::get('portal/login', [PortalAuthController::class, 'login'])
        ->name('portal.login');

    Route::post('login', [AuthenticatedSessionController::class, 'store'])
        ->middleware('sso.only');

    Route::get('forgot-password', [PasswordResetLinkController::class, 'create'])
        ->middleware('sso.only')
        ->name('password.request');

    Route::post('forgot-password', [PasswordResetLinkController::class, 'store'])
        ->middleware('sso.only')
        ->name('password.email');

    Route::get('reset-password/{token}', [NewPasswordController::class, 'create'])
        ->middleware('sso.only')
        ->name('password.reset');

    Route::post('reset-password', [NewPasswordController::class, 'store'])
        ->middleware('sso.only')
        ->name('password.store');
});

Route::middleware('auth')->group(function () {
    Route::get('portal/route', [PortalAuthController::class, 'route'])
        ->name('portal.route');

    Route::get('verify-email', EmailVerificationPromptController::class)
        ->name('verification.notice');

    Route::get('verify-email/{id}/{hash}', VerifyEmailController::class)
        ->middleware(['signed', 'throttle:6,1'])
        ->name('verification.verify');

    Route::post('email/verification-notification', [EmailVerificationNotificationController::class, 'store'])
        ->middleware('throttle:6,1')
        ->name('verification.send');

    Route::get('confirm-password', [ConfirmablePasswordController::class, 'show'])
        ->name('password.confirm');

    Route::post('confirm-password', [ConfirmablePasswordController::class, 'store']);

    Route::post('logout', [AuthenticatedSessionController::class, 'destroy'])
        ->name('logout');
});
