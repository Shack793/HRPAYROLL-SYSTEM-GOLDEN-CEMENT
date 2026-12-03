import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readFaceApiSuccess } from '../../resources/js/utils/face-api-response.js';

const messages = {
    failed: 'Face verification failed.',
    unexpected: 'Unexpected attendance response.',
};

test('rejects a successful HTML response instead of reporting a saved face', async () => {
    const response = new Response('<html>Sign in</html>', {
        headers: { 'content-type': 'text/html' },
        status: 200,
    });

    await assert.rejects(readFaceApiSuccess(response, messages), /Unexpected attendance response/);
});

test('rejects a JSON response unless the API explicitly confirms success', async () => {
    const response = Response.json({ message: 'Enrollment was not saved.' });

    await assert.rejects(readFaceApiSuccess(response, messages), /Enrollment was not saved/);
});

test('rejects a JSON response with no API object', async () => {
    const response = Response.json(null);

    await assert.rejects(readFaceApiSuccess(response, messages), /Unexpected attendance response/);
});

test('shows Laravel validation details for failed face requests', async () => {
    const response = Response.json(
        {
            message: 'The given data was invalid.',
            errors: { image: ['The image field is required.'] },
        },
        { status: 422 },
    );

    await assert.rejects(readFaceApiSuccess(response, messages), /The image field is required/);
});

test('accepts a JSON response only when the API confirms success', async () => {
    const expected = { success: true, message: 'Face profile saved.' };
    const response = Response.json(expected);

    assert.deepEqual(await readFaceApiSuccess(response, messages), expected);
});
