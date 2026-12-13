<?php

return [

    /*
    |--------------------------------------------------------------------------
    | Third Party Services
    |--------------------------------------------------------------------------
    |
    | This file is for storing the credentials for third party services such
    | as Mailgun, Postmark, AWS and more. This file provides the de facto
    | location for this type of information, allowing packages to have
    | a conventional file to locate the various service credentials.
    |
    */

    'postmark' => [
        'token' => env('POSTMARK_TOKEN'),
    ],

    'ses' => [
        'key' => env('AWS_ACCESS_KEY_ID'),
        'secret' => env('AWS_SECRET_ACCESS_KEY'),
        'region' => env('AWS_DEFAULT_REGION', 'us-east-1'),
    ],

    'resend' => [
        'key' => env('RESEND_KEY'),
    ],

    'slack' => [
        'notifications' => [
            'bot_user_oauth_token' => env('SLACK_BOT_USER_OAUTH_TOKEN'),
            'channel' => env('SLACK_BOT_USER_DEFAULT_CHANNEL'),
        ],
    ],

    'webauthn' => [
        'rp_id' => env('WEBAUTHN_RP_ID'),
    ],

    'keycloak' => [
        'client_id' => env('KEYCLOAK_CLIENT_ID'),
        'client_secret' => env('KEYCLOAK_CLIENT_SECRET'),
        'redirect' => env('KEYCLOAK_REDIRECT_URI'),
        'base_url' => env('KEYCLOAK_BASE_URL'),
        'realms' => env('KEYCLOAK_REALM', 'pms'),
        // Token issuer when it differs from base_url (public vs internal address).
        'issuer' => env('KEYCLOAK_ISSUER'),
        // Where this server reaches Keycloak when the browser uses another address (a tunnel or proxy in front).
        'internal_url' => env('KEYCLOAK_INTERNAL_URL'),
        'admin_url' => env('KEYCLOAK_ADMIN_URL', env('KEYCLOAK_INTERNAL_URL', env('KEYCLOAK_BASE_URL'))),
        'admin_client_id' => env('KEYCLOAK_ADMIN_CLIENT_ID'),
        'admin_client_secret' => env('KEYCLOAK_ADMIN_CLIENT_SECRET'),
    ],

    'finance' => [
        'url' => env('FINANCE_APP_URL', '/finance'),
        'local_url' => env('FINANCE_LOCAL_APP_URL', 'http://localhost:3100/finance'),
    ],

    'plant' => [
        'url' => env('PLANT_APP_URL', '/operations'),
        'local_url' => env('PLANT_LOCAL_APP_URL', 'http://localhost:3000/operations'),
    ],

];
