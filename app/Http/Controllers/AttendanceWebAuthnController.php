<?php

namespace App\Http\Controllers;

use App\Models\WebAuthnCredential;
use App\Services\WorkAreaNetwork;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Log;
use lbuchs\WebAuthn\Binary\ByteBuffer;
use lbuchs\WebAuthn\WebAuthn;
use lbuchs\WebAuthn\WebAuthnException;

class AttendanceWebAuthnController extends Controller
{
    public function status(): JsonResponse
    {
        return response()->json([
            'hasPasskey' => WebAuthnCredential::where('user_id', Auth::id())->exists(),
        ]);
    }

    public function registrationOptions(Request $request): JsonResponse
    {
        if ($response = $this->requireWorkAreaNetwork($request)) {
            return $response;
        }

        $user = Auth::user();
        if (! $user->employee()->exists()) {
            return response()->json(['message' => __('Only employees can register an attendance passkey.')], 403);
        }

        $webAuthn = $this->newWebAuthn($request);
        $userHandle = $this->userHandle($user->id);
        $credentialIds = WebAuthnCredential::where('user_id', $user->id)
            ->pluck('credential_id')
            ->map(fn ($credentialId) => ByteBuffer::fromBase64Url($credentialId)->getBinaryString())
            ->all();

        $options = $webAuthn->getCreateArgs(
            $userHandle,
            (string) ($user->email ?: $user->id),
            (string) $user->name,
            120,
            true,
            true,
            false,
            $credentialIds
        );

        $this->storeChallenge('registration', null, $webAuthn);

        return response()->json($options);
    }

    public function register(Request $request): JsonResponse
    {
        if ($response = $this->requireWorkAreaNetwork($request)) {
            return $response;
        }

        $validated = $request->validate([
            'id' => 'required|string|max:2048',
            'rawId' => 'required|string|max:2048',
            'response.clientDataJSON' => 'required|string|max:8192',
            'response.attestationObject' => 'required|string|max:16384',
        ]);

        if (! hash_equals($validated['id'], $validated['rawId'])) {
            return response()->json(['message' => __('Passkey registration response is invalid.')], 422);
        }

        $challenge = $this->takeChallenge('registration');
        if (! $challenge) {
            return response()->json(['message' => __('Registration expired. Please try again.')], 422);
        }

        try {
            $webAuthn = $this->newWebAuthn($request);
            $credential = $webAuthn->processCreate(
                ByteBuffer::fromBase64Url($validated['response']['clientDataJSON'])->getBinaryString(),
                ByteBuffer::fromBase64Url($validated['response']['attestationObject'])->getBinaryString(),
                $challenge['challenge'],
                true,
                true,
                false,
                false
            );
        } catch (WebAuthnException $exception) {
            Log::notice('Attendance passkey registration rejected', ['reason' => $exception->getMessage()]);

            return response()->json(['message' => __('Passkey registration could not be verified.')], 422);
        }

        if (! hash_equals($validated['rawId'], $this->base64UrlEncode($credential->credentialId))) {
            return response()->json(['message' => __('Passkey registration response is invalid.')], 422);
        }

        WebAuthnCredential::create([
            'user_id' => Auth::id(),
            'credential_id' => $validated['rawId'],
            'credential_id_hash' => hash('sha256', $credential->credentialId),
            'public_key' => $credential->credentialPublicKey,
            'signature_counter' => $credential->signatureCounter ?? 0,
            'name' => 'Work device',
        ]);

        return response()->json(['success' => true, 'message' => __('Device biometric passkey registered.')]);
    }

    public function assertionOptions(Request $request): JsonResponse
    {
        if ($response = $this->requireWorkAreaNetwork($request)) {
            return $response;
        }

        $validated = $request->validate([
            'action' => 'required|in:clock-in,clock-out',
        ]);

        $credentialIds = WebAuthnCredential::where('user_id', Auth::id())
            ->pluck('credential_id')
            ->map(fn ($credentialId) => ByteBuffer::fromBase64Url($credentialId)->getBinaryString())
            ->all();

        if ($credentialIds === []) {
            return response()->json(['message' => __('Register a device biometric passkey before clocking attendance.')], 409);
        }

        $webAuthn = $this->newWebAuthn($request);
        $options = $webAuthn->getGetArgs($credentialIds, 120, false, false, false, false, true, true);
        $this->storeChallenge('assertion', $validated['action'], $webAuthn);

        return response()->json($options);
    }

    public function verifyAssertion(Request $request): JsonResponse
    {
        if ($response = $this->requireWorkAreaNetwork($request)) {
            return $response;
        }

        $validated = $request->validate([
            'id' => 'required|string|max:2048',
            'rawId' => 'required|string|max:2048',
            'response.clientDataJSON' => 'required|string|max:8192',
            'response.authenticatorData' => 'required|string|max:8192',
            'response.signature' => 'required|string|max:8192',
            'response.userHandle' => 'nullable|string|max:2048',
        ]);

        if (! hash_equals($validated['id'], $validated['rawId'])) {
            return response()->json(['message' => __('Biometric verification response is invalid.')], 422);
        }

        $challenge = $this->takeChallenge('assertion');
        if (! $challenge || ! in_array($challenge['action'], ['clock-in', 'clock-out'], true)) {
            return response()->json(['message' => __('Verification expired. Please try again.')], 422);
        }

        try {
            $credentialId = ByteBuffer::fromBase64Url($validated['rawId'])->getBinaryString();
        } catch (WebAuthnException) {
            return response()->json(['message' => __('Biometric verification response is invalid.')], 422);
        }

        $credential = WebAuthnCredential::where('user_id', Auth::id())
            ->where('credential_id_hash', hash('sha256', $credentialId))
            ->first();

        if (! $credential || ! hash_equals($credential->credential_id, $validated['rawId'])) {
            return response()->json(['message' => __('This device is not registered for your account.')], 403);
        }

        if (! empty($validated['response']['userHandle'])) {
            try {
                $userHandle = ByteBuffer::fromBase64Url($validated['response']['userHandle'])->getBinaryString();
            } catch (WebAuthnException) {
                return response()->json(['message' => __('Biometric verification response is invalid.')], 422);
            }

            if (! hash_equals($this->userHandle((int) Auth::id()), $userHandle)) {
                return response()->json(['message' => __('Biometric credential does not match your account.')], 403);
            }
        }

        try {
            $webAuthn = $this->newWebAuthn($request);
            $webAuthn->processGet(
                ByteBuffer::fromBase64Url($validated['response']['clientDataJSON'])->getBinaryString(),
                ByteBuffer::fromBase64Url($validated['response']['authenticatorData'])->getBinaryString(),
                ByteBuffer::fromBase64Url($validated['response']['signature'])->getBinaryString(),
                $credential->public_key,
                $challenge['challenge'],
                $credential->signature_counter,
                true,
                true
            );
        } catch (WebAuthnException $exception) {
            Log::notice('Attendance passkey assertion rejected', ['reason' => $exception->getMessage()]);

            return response()->json(['message' => __('Biometric verification failed.')], 422);
        }

        $credential->update(['signature_counter' => $webAuthn->getSignatureCounter() ?? $credential->signature_counter]);

        session()->put('attendance_webauthn_verified', [
            'user_id' => Auth::id(),
            'action' => $challenge['action'],
            'expires_at' => now()->addSeconds(60)->timestamp,
        ]);

        return response()->json(['success' => true]);
    }

    private function requireWorkAreaNetwork(Request $request): ?JsonResponse
    {
        if (! WorkAreaNetwork::isEnabled()) {
            return response()->json(['message' => __('An administrator must enable IP Restriction and configure the work-area network first.')], 403);
        }

        if (! WorkAreaNetwork::allows($request->ip())) {
            return response()->json(['message' => __('Connect to an allowed work-area network to use device biometrics.')], 403);
        }

        return null;
    }

    private function newWebAuthn(Request $request): WebAuthn
    {
        $appHost = parse_url((string) config('app.url'), PHP_URL_HOST);
        $relyingPartyId = config('services.webauthn.rp_id') ?: $appHost ?: $request->getHost();

        return new WebAuthn('Golden Cement', (string) $relyingPartyId, ['none'], true);
    }

    private function storeChallenge(string $purpose, ?string $action, WebAuthn $webAuthn): void
    {
        session()->put('attendance_webauthn_challenge', [
            'purpose' => $purpose,
            'action' => $action,
            'user_id' => Auth::id(),
            'challenge' => $webAuthn->getChallenge()->getBinaryString(),
            'issued_at' => now()->timestamp,
        ]);
    }

    private function takeChallenge(string $purpose): ?array
    {
        $challenge = session()->pull('attendance_webauthn_challenge');
        if (! is_array($challenge)
            || ($challenge['purpose'] ?? null) !== $purpose
            || (int) ($challenge['user_id'] ?? 0) !== (int) Auth::id()
            || now()->timestamp - (int) ($challenge['issued_at'] ?? 0) > 180) {
            return null;
        }

        return $challenge;
    }

    private function userHandle(int $userId): string
    {
        return hash('sha256', 'golden-cement-attendance-user:'.$userId, true);
    }

    private function base64UrlEncode(string $value): string
    {
        return rtrim(strtr(base64_encode($value), '+/', '-_'), '=');
    }
}
