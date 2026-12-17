<?php
// Tests for SafeUpload: double extensions, content mismatch, hidden payloads and clean files.

use App\Rules\SafeUpload;
use Illuminate\Http\UploadedFile;

function png(): string
{
    return base64_decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==');
}

function pdf(string $extra = ''): string
{
    return "%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R $extra >>\nendobj\n2 0 obj\n<< /Type /Pages /Kids [] /Count 0 >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n";
}

function problem(string $name, string $content): ?string
{
    return SafeUpload::error(UploadedFile::fake()->createWithContent($name, $content));
}

test('a clean png passes', function () {
    expect(problem('photo.png', png()))->toBeNull();
});

test('a clean pdf passes', function () {
    expect(problem('letter.pdf', pdf()))->toBeNull();
});

test('a double extension is refused', function () {
    expect(problem('report.pdf.exe', pdf()))->toContain('two extensions');
    expect(problem('shell.php.jpg', png()))->toContain('two extensions');
});

test('a dotted name with no known inner extension passes', function () {
    expect(problem('my.report.v2.pdf', pdf()))->toBeNull();
});

test('php code hidden in a jpg is refused', function () {
    expect(problem('photo.jpg', "\xFF\xD8\xFF\xE0<?php system(\$_GET['c']); ?>"))->not->toBeNull();
});

test('a png renamed to jpg does not match its extension', function () {
    expect(problem('photo.jpg', png()))->toContain('does not match');
});

test('a pdf with javascript is refused', function () {
    expect(problem('bad.pdf', pdf('/OpenAction << /S /JavaScript /JS (app.alert(1)) >>')))->toContain('active content');
});

test('an executable is refused', function () {
    expect(problem('tool.txt', "MZ\x90\x00\x03\x00\x00\x00\x04\x00\x00\x00\xFF\xFF"))->not->toBeNull();
});

test('control characters in a name are refused', function () {
    expect(problem("photo\x00.png", png()))->toContain('invalid characters');
});

function officeZip(array $entries): string
{
    $path = tempnam(sys_get_temp_dir(), 'ofc');
    $zip = new ZipArchive();
    $zip->open($path, ZipArchive::OVERWRITE);
    foreach ($entries as $entry => $body) {
        $zip->addFromString($entry, $body);
    }
    $zip->close();
    $bytes = file_get_contents($path);
    unlink($path);

    return $bytes;
}

test('an office document passes but one with macros is refused', function () {
    $clean = ['[Content_Types].xml' => '<Types/>', 'word/document.xml' => '<w:document/>'];
    expect(problem('cv.docx', officeZip($clean)))->toBeNull();
    expect(problem('cv.docx', officeZip($clean + ['word/vbaProject.bin' => 'x'])))->toContain('macros');
    expect(problem('cv.pdf', officeZip($clean)))->not->toBeNull();
});

// Random-looking bytes that are the same on every run. Fresh random_bytes() spelled a marker such as
// "<svg " or "<html" in about one run in fifty, which failed CI by chance.
function noise(string $seed, int $length): string
{
    $out = '';
    for ($block = 0; strlen($out) < $length; $block++) {
        $out .= hash('sha512', "$seed:$block", true);
    }
    return substr($out, 0, $length);
}

test('random compressed-looking payloads behind image headers are not refused', function () {
    for ($i = 0; $i < 40; $i++) {
        $body = "\xFF\xD8\xFF\xE0\x00\x10JFIF\x00" . noise("jpg-$i", 5 * 1024 * 1024);
        expect(problem('photo.jpg', $body))->toBeNull();
    }
    for ($i = 0; $i < 10; $i++) {
        $body = substr(png(), 0, 33) . noise("png-$i", 5 * 1024 * 1024);
        expect(problem('photo.png', $body))->toBeNull();
    }
});

test('a text file with a short php tag is still refused and /JSON in a pdf is not', function () {
    expect(problem('notes.txt', 'hello <?= $x ?>'))->not->toBeNull();
    expect(problem('doc.pdf', pdf('/JSON 1')))->toBeNull();
});
