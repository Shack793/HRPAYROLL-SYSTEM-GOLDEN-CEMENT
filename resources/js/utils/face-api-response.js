/**
 * @typedef {{
 *   success?: boolean;
 *   message?: string;
 *   errors?: Record<string, string | string[]>;
 * }} FaceApiResult
 */

/**
 * @param {Response} response
 * @param {{ failed: string; unexpected: string }} messages
 * @returns {Promise<FaceApiResult>}
 */
export async function readFaceApiSuccess(response, messages) {
    const contentType = response.headers.get('content-type')?.toLowerCase() ?? '';
    if (response.redirected || !contentType.includes('application/json')) {
        throw new Error(messages.unexpected);
    }

    /** @type {unknown} */
    let payload;
    try {
        payload = await response.json();
    } catch {
        throw new Error(messages.unexpected);
    }

    if (!payload || typeof payload !== 'object' || Array.isArray(payload)) {
        throw new Error(messages.unexpected);
    }

    const result = /** @type {FaceApiResult} */ (payload);
    const validationError = Object.values(result.errors ?? {})
        .map((error) => (Array.isArray(error) ? error[0] : error))
        .find((error) => typeof error === 'string');

    if (!response.ok || result.success !== true) {
        throw new Error(validationError || result.message || messages.failed);
    }

    return result;
}
