<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;
use Illuminate\Support\Facades\Session;

/**
 * Ties an HR session to the Keycloak session (sid) it was started from, so that a
 * back-channel logout can end it.
 */
class KeycloakSession extends Model
{
    protected $fillable = ['sid', 'session_id', 'user_id'];

    public static function record(string $sid, string $sessionId, ?int $userId): void
    {
        static::updateOrCreate(['session_id' => $sessionId], ['sid' => $sid, 'user_id' => $userId]);
    }

    /** Destroy every HR session started from the Keycloak session; returns how many. */
    public static function endAll(string $sid): int
    {
        $handler = Session::driver()->getHandler();
        $rows = static::where('sid', $sid)->get();

        foreach ($rows as $row) {
            $handler->destroy($row->session_id);
            $row->delete();
        }

        return $rows->count();
    }

    public static function forget(string $sessionId): void
    {
        static::where('session_id', $sessionId)->delete();
    }
}
