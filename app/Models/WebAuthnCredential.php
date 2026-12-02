<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;

class WebAuthnCredential extends Model
{
    protected $fillable = [
        'user_id',
        'credential_id',
        'credential_id_hash',
        'public_key',
        'signature_counter',
        'name',
    ];

    protected $casts = [
        'signature_counter' => 'integer',
    ];
}
