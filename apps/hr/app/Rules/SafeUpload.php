<?php
// Refuses uploads whose name, real content or hidden payload is unsafe.

namespace App\Rules;

use Closure;
use Illuminate\Contracts\Validation\ValidationRule;
use Illuminate\Http\UploadedFile;
use ZipArchive;

class SafeUpload implements ValidationRule
{
    private const KNOWN_EXTENSIONS = [
        'php', 'php3', 'php4', 'php5', 'php6', 'php7', 'php8', 'phtml', 'phar', 'pht', 'exe', 'dll', 'com', 'bat', 'cmd',
        'sh', 'bash', 'ps1', 'vbs', 'js', 'mjs', 'jar', 'war', 'jsp', 'asp', 'aspx', 'cgi', 'pl', 'py', 'rb', 'html',
        'htm', 'xhtml', 'svg', 'xml', 'htaccess', 'msi', 'scr', 'apk', 'app', 'dmg', 'pdf', 'jpg', 'jpeg', 'png', 'gif',
        'webp', 'bmp', 'tif', 'tiff', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'csv', 'txt', 'zip', 'rar', '7z', 'gz', 'tar',
    ];

    private const OFFICE_ZIP = ['docx', 'xlsx', 'pptx'];

    private const ZIP_MIMES = [
        'application/zip',
        'application/x-zip-compressed',
        'application/octet-stream',
        'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        'application/vnd.openxmlformats-officedocument.presentationml.presentation',
    ];

    private const OLE_MIMES = [
        'application/msword',
        'application/vnd.ms-excel',
        'application/vnd.ms-powerpoint',
        'application/CDFV2',
        'application/x-ole-storage',
        'application/octet-stream',
    ];

    private const TEXT_MARKERS = ['<?php', '<?=', '<script', '<html', '<iframe', '<svg', 'javascript:', 'vbscript:', 'onerror=', 'onload='];

    private const BINARY_MARKERS = ['<?php', '<script', '<html', '<iframe', 'javascript:', 'vbscript:', 'onerror=', 'onload='];

    public static function mimeMap(): array
    {
        return [
            'jpg' => ['image/jpeg'],
            'jpeg' => ['image/jpeg'],
            'png' => ['image/png'],
            'gif' => ['image/gif'],
            'webp' => ['image/webp'],
            'bmp' => ['image/bmp', 'image/x-ms-bmp'],
            'pdf' => ['application/pdf'],
            'txt' => ['text/plain', 'inode/x-empty', 'application/x-empty'],
            'csv' => ['text/plain', 'text/csv', 'application/csv', 'inode/x-empty', 'application/x-empty'],
            'json' => ['application/json', 'text/plain'],
            'doc' => self::OLE_MIMES,
            'xls' => array_merge(self::OLE_MIMES, ['text/plain', 'text/csv']),
            'ppt' => self::OLE_MIMES,
            'docx' => self::ZIP_MIMES,
            'xlsx' => self::ZIP_MIMES,
            'pptx' => self::ZIP_MIMES,
        ];
    }

    public function validate(string $attribute, mixed $value, Closure $fail): void
    {
        if (!$value instanceof UploadedFile) {
            return;
        }

        $error = self::error($value);
        if ($error !== null) {
            $fail($error);
        }
    }

    public static function hasActiveContent(string $binary, bool $text = false): bool
    {
        $lower = strtolower($binary);
        foreach ($text ? self::TEXT_MARKERS : self::BINARY_MARKERS as $marker) {
            if (str_contains($lower, $marker)) {
                return true;
            }
        }

        return !$text && preg_match('~<svg[\s>/]~', $lower) === 1;
    }

    public static function error(UploadedFile $file): ?string
    {
        $name = basename(str_replace('\\', '/', (string) $file->getClientOriginalName()));

        if (preg_match('/[\x00-\x1F\x7F]/', $name)) {
            return __('The file name contains invalid characters.');
        }

        $parts = explode('.', ltrim($name, '.'));
        $extensions = array_map('strtolower', array_slice($parts, 1));
        if (count($extensions) > 1) {
            foreach (array_slice($extensions, 0, -1) as $inner) {
                if (in_array($inner, self::KNOWN_EXTENSIONS, true)) {
                    return __('Rename the file: names with two extensions (like report.pdf.exe) are not accepted.');
                }
            }
        }

        $extension = strtolower($file->getClientOriginalExtension());
        $path = $file->getRealPath();
        if ($path === false || !is_readable($path)) {
            return __('The uploaded file could not be read.');
        }

        $detected = (new \finfo(FILEINFO_MIME_TYPE))->file($path) ?: 'application/octet-stream';
        $map = self::mimeMap();
        if (isset($map[$extension]) && !in_array($detected, $map[$extension], true)) {
            return __('The file content does not match its extension.');
        }

        $handle = fopen($path, 'rb');
        if ($handle === false) {
            return __('The uploaded file could not be read.');
        }

        $head = (string) fread($handle, 8);
        $isOffice = in_array($extension, self::OFFICE_ZIP, true) && in_array($detected, self::ZIP_MIMES, true);
        $isText = str_starts_with($detected, 'text/') || $detected === 'application/json' || in_array($extension, ['txt', 'csv', 'json'], true);

        if (str_starts_with($head, "PK\x03\x04") && !$isOffice) {
            fclose($handle);
            return __('Archives and executable files are not accepted.');
        }
        if (
            (str_starts_with($head, 'MZ') && !$isText)
            || str_starts_with($head, "\x7fELF")
            || str_starts_with($head, "\xCA\xFE\xBA\xBE")
            || str_starts_with($head, "\xFE\xED\xFA")
            || str_starts_with($head, 'Rar!')
            || str_starts_with($head, "7z\xBC\xAF")
        ) {
            fclose($handle);
            return __('Archives and executable files are not accepted.');
        }

        $isPdf = str_starts_with($head, '%PDF') || $extension === 'pdf';
        rewind($handle);
        $carry = '';
        while (!feof($handle)) {
            $chunk = fread($handle, 1048576);
            if ($chunk === false || $chunk === '') {
                break;
            }
            $buffer = $carry . $chunk;
            $lower = strtolower($buffer);
            if (self::hasActiveContent($buffer, $isText)) {
                fclose($handle);
                return __('The file contains active content and is not accepted.');
            }
            if ($isPdf && preg_match('~/(JavaScript|JS)[\s(<\[/>]|/(Launch|EmbeddedFile|RichMedia)(?![A-Za-z])~', $buffer)) {
                fclose($handle);
                return __('The file contains active content and is not accepted.');
            }
            $carry = substr($buffer, -32);
        }
        fclose($handle);

        if ($isOffice) {
            $zip = new ZipArchive();
            if ($zip->open($path) !== true) {
                return __('The document could not be read.');
            }
            for ($i = 0; $i < $zip->numFiles; $i++) {
                if (str_contains(strtolower((string) $zip->getNameIndex($i)), 'vbaproject.bin')) {
                    $zip->close();
                    return __('Documents containing macros are not accepted.');
                }
            }
            $zip->close();
        }

        return null;
    }
}
