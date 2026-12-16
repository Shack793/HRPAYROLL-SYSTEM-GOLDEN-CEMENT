<?php

namespace App\Http\Controllers;

use Illuminate\Http\Request;
use Illuminate\Http\Response;

class CookieConsentController extends Controller
{
    public function store(Request $request)
    {
        $request->validate([
            'necessary' => 'nullable|boolean',
            'analytics' => 'nullable|boolean',
            'marketing' => 'nullable|boolean',
            'timestamp' => 'nullable|string|max:64',
            'consentType' => 'nullable|string|max:50',
            'userAgent' => 'nullable|string|max:500',
            'language' => 'nullable|string|max:50',
            'url' => 'nullable|string|max:2048',
            'ip' => 'nullable|string|max:64',
            'country' => 'nullable|string|max:100',
            'city' => 'nullable|string|max:100',
            'region' => 'nullable|string|max:100',
        ]);

        $keys = ['necessary', 'analytics', 'marketing', 'timestamp', 'consentType', 'userAgent', 'language', 'url', 'ip', 'country', 'city', 'region'];
        $input = $request->only($keys);
        $data = [];
        foreach ($keys as $key) {
            $data[$key] = $input[$key] ?? '';
        }
        $csvFile = storage_path('app/cookie-consents.csv');

        if (!file_exists($csvFile)) {
            file_put_contents($csvFile, implode(',', $keys) . "\n");
        }

        $values = array_map(function ($value) {
            if (is_bool($value)) {
                return $value ? 'true' : 'false';
            }
            $value = str_replace(["\r", "\n"], ' ', (string) $value);
            if ($value !== '' && in_array($value[0], ['=', '+', '-', '@', "\t"], true)) {
                $value = "'" . $value;
            }
            return '"' . str_replace('"', '""', $value) . '"';
        }, array_values($data));

        file_put_contents($csvFile, implode(',', $values) . "\n", FILE_APPEND | LOCK_EX);

        return response()->json(['success' => true]);
    }

    public function download()
    {
        $csvFile = storage_path('app/cookie-consents.csv');
        
        if (!file_exists($csvFile)) {
            abort(404, 'No cookie consent data found');
        }
        
        return response()->download($csvFile, 'cookie-consents-' . date('Y-m-d') . '.csv');
    }
}