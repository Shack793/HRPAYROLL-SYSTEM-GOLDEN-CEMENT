import { useCallback, useEffect, useRef, useState } from 'react';
import { Camera, CheckCircle2, Loader2, ScanFace, ShieldCheck } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { Button } from '@/components/ui/button';
import { readFaceApiSuccess } from '@/utils/face-api-response';

type FaceApi = typeof import('@vladmandic/face-api');
type TensorFlowBackendRuntime = {
    setBackend: (name: 'cpu') => Promise<boolean>;
    ready: () => Promise<void>;
};

const MODEL_URL = '/models/face-api';

/** Consecutive frames with a detected face before the dialog saves automatically. */
const AUTO_SUBMIT_FRAMES = 6;

let faceApiPromise: Promise<FaceApi> | null = null;

const getFaceApi = (): Promise<FaceApi> => {
    if (!faceApiPromise) {
        faceApiPromise = (async () => {
            const faceapi = await import('@vladmandic/face-api');

            // face-api exports these runtime methods but omits them from its declarations.
            const tf = faceapi.tf as typeof faceapi.tf & Partial<TensorFlowBackendRuntime>;
            if (typeof tf.setBackend !== 'function' || typeof tf.ready !== 'function') {
                throw new Error('TensorFlow.js backend initialization is unavailable.');
            }
            if (!await tf.setBackend('cpu')) {
                throw new Error('TensorFlow.js CPU backend could not be initialized.');
            }
            await tf.ready();

            await Promise.all([
                faceapi.nets.tinyFaceDetector.loadFromUri(MODEL_URL),
                faceapi.nets.faceLandmark68TinyNet.loadFromUri(MODEL_URL),
                faceapi.nets.faceRecognitionNet.loadFromUri(MODEL_URL),
            ]);
            return faceapi;
        })().catch((error) => {
            faceApiPromise = null;
            throw error;
        });
    }

    return faceApiPromise;
};

export interface FaceVerificationDialogProps {
    open: boolean;
    mode: 'enroll' | 'verify';
    action?: 'clock-in' | 'clock-out';
    onClose: () => void;
    onSuccess: (result?: unknown) => void;
}

export default function FaceVerificationDialog({
    open,
    mode,
    action = 'clock-in',
    onClose,
    onSuccess,
}: FaceVerificationDialogProps) {
    const { t } = useTranslation();
    const videoRef = useRef<HTMLVideoElement>(null);
    const canvasRef = useRef<HTMLCanvasElement>(null);
    const streamRef = useRef<MediaStream | null>(null);
    const loopRef = useRef<number | null>(null);
    const loopActiveRef = useRef(false);
    const latestDescriptor = useRef<Float32Array | null>(null);
    const busyRef = useRef(false);
    const submittingRef = useRef(false);
    const stableFramesRef = useRef(0);
    const autoSubmittedRef = useRef(false);
    const retryTimerRef = useRef<number | null>(null);
    const submitRef = useRef<(() => void) | null>(null);

    const [isPreparing, setIsPreparing] = useState(false);
    const [isProcessing, setIsProcessing] = useState(false);
    const [faceDetected, setFaceDetected] = useState(false);
    const [message, setMessage] = useState<string | null>(null);
    const [error, setError] = useState<string | null>(null);

    const stopCamera = useCallback(() => {
        loopActiveRef.current = false;
        if (loopRef.current !== null) {
            window.cancelAnimationFrame(loopRef.current);
            loopRef.current = null;
        }
        if (streamRef.current) {
            streamRef.current.getTracks().forEach((track) => track.stop());
            streamRef.current = null;
        }
        if (videoRef.current) {
            videoRef.current.srcObject = null;
        }
        latestDescriptor.current = null;
        setFaceDetected(false);
    }, []);

    const drawDetection = useCallback((box: { x: number; y: number; width: number; height: number }) => {
        const canvas = canvasRef.current;
        const video = videoRef.current;
        if (!canvas || !video) return;

        const width = video.videoWidth || 640;
        const height = video.videoHeight || 480;
        if (canvas.width !== width || canvas.height !== height) {
            canvas.width = width;
            canvas.height = height;
        }

        const ctx = canvas.getContext('2d');
        if (!ctx) return;

        ctx.clearRect(0, 0, width, height);
        ctx.strokeStyle = '#22c55e';
        ctx.lineWidth = 4;
        ctx.strokeRect(box.x, box.y, box.width, box.height);
    }, []);

    const captureImage = useCallback((): string | null => {
        const video = videoRef.current;
        if (!video || !video.videoWidth || !video.videoHeight) return null;

        const canvas = document.createElement('canvas');
        canvas.width = video.videoWidth;
        canvas.height = video.videoHeight;
        const ctx = canvas.getContext('2d');
        if (!ctx) return null;

        ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
        return canvas.toDataURL('image/jpeg', 0.85);
    }, []);

    const startDetectionLoop = useCallback(async () => {
        const faceapi = await getFaceApi();
        const video = videoRef.current;
        if (!video) return;

        const options = new faceapi.TinyFaceDetectorOptions({ inputSize: 224, scoreThreshold: 0.45 });

        const detect = async () => {
            if (!loopActiveRef.current) return;

            if (!videoRef.current || videoRef.current.readyState < 2) {
                loopRef.current = window.requestAnimationFrame(detect);
                return;
            }

            if (!busyRef.current) {
                busyRef.current = true;
                try {
                    const result = await faceapi
                        .detectSingleFace(video, options)
                        .withFaceLandmarks(true)
                        .withFaceDescriptor();

                    if (result) {
                        latestDescriptor.current = result.descriptor;
                        setFaceDetected(true);
                        drawDetection(result.detection.box);

                        stableFramesRef.current += 1;
                        if (!autoSubmittedRef.current && !submittingRef.current && stableFramesRef.current >= AUTO_SUBMIT_FRAMES) {
                            autoSubmittedRef.current = true;
                            submitRef.current?.();
                        }
                    } else {
                        latestDescriptor.current = null;
                        stableFramesRef.current = 0;
                        setFaceDetected(false);
                        const canvas = canvasRef.current;
                        canvas?.getContext('2d')?.clearRect(0, 0, canvas.width, canvas.height);
                    }
                } catch {
                    // Ignore transient detection errors while the video warms up.
                } finally {
                    busyRef.current = false;
                }
            }

            if (loopActiveRef.current) {
                loopRef.current = window.requestAnimationFrame(detect);
            }
        };

        loopActiveRef.current = true;
        detect();
    }, [drawDetection]);

    useEffect(() => {
        if (!open) {
            if (retryTimerRef.current !== null) {
                window.clearTimeout(retryTimerRef.current);
                retryTimerRef.current = null;
            }
            stopCamera();
            return;
        }

        let cancelled = false;
        stableFramesRef.current = 0;
        autoSubmittedRef.current = false;
        setError(null);
        setMessage(null);
        setIsPreparing(true);

        const boot = async () => {
            try {
                if (!window.isSecureContext) {
                    throw new DOMException(t('Camera access requires HTTPS (or localhost). Open this site over HTTPS to use face clock-in.'), 'SecurityError');
                }
                if (!navigator.mediaDevices?.getUserMedia) {
                    throw new Error(t('This browser does not support webcam access.'));
                }

                await getFaceApi();
                if (cancelled) return;

                const stream = await navigator.mediaDevices.getUserMedia({
                    video: { facingMode: 'user', width: { ideal: 640 }, height: { ideal: 480 } },
                    audio: false,
                });
                if (cancelled) {
                    stream.getTracks().forEach((track) => track.stop());
                    return;
                }

                streamRef.current = stream;
                if (videoRef.current) {
                    videoRef.current.srcObject = stream;
                    await videoRef.current.play().catch(() => undefined);
                }

                await startDetectionLoop();
            } catch (err) {
                const raw = err instanceof Error ? err.message : String(err);
                const name = err instanceof Error ? err.name : '';
                const friendly = name === 'NotAllowedError' || /permission|denied|notallowed/i.test(raw)
                    ? t('Camera permission was denied. Allow camera access and try again.')
                    : name === 'NotFoundError'
                        ? t('No camera was found. Connect a webcam and try again.')
                        : name === 'NotReadableError'
                            ? t('The camera is already in use by another app. Close it and try again.')
                            : name === 'SecurityError' || !window.isSecureContext
                                ? t('Camera access requires HTTPS (or localhost). Open this site over HTTPS to use face clock-in.')
                                : /failed to fetch|networkerror|load from uri|404/i.test(raw)
                                    ? t('Could not load the face recognition models from /models/face-api. Ask your administrator to deploy the model files.')
                                    : raw;
                setError(friendly);
            } finally {
                if (!cancelled) setIsPreparing(false);
            }
        };

        boot();

        return () => {
            cancelled = true;
            if (retryTimerRef.current !== null) {
                window.clearTimeout(retryTimerRef.current);
                retryTimerRef.current = null;
            }
            stopCamera();
        };
    }, [open, startDetectionLoop, stopCamera, t]);

    const rearmAutoSubmit = (delay = 2500) => {
        if (retryTimerRef.current !== null) {
            window.clearTimeout(retryTimerRef.current);
        }
        retryTimerRef.current = window.setTimeout(() => {
            retryTimerRef.current = null;
            stableFramesRef.current = 0;
            autoSubmittedRef.current = false;
        }, delay);
    };

    const submit = async () => {
        if (submittingRef.current) return;

        const descriptor = latestDescriptor.current;
        if (!descriptor) {
            setError(t('No face detected. Look directly at the camera.'));
            rearmAutoSubmit(1200);
            return;
        }

        const image = captureImage();
        if (!image) {
            setError(t('Could not capture the camera image. Please try again.'));
            rearmAutoSubmit();
            return;
        }

        submittingRef.current = true;
        setIsProcessing(true);
        setError(null);
        setMessage(null);

        let status = 0;
        try {
            const csrfToken = document.querySelector<HTMLMetaElement>('meta[name="csrf-token"]')?.content;
            if (!csrfToken) {
                throw new Error(t('Unable to verify this request. Refresh the page and try again.'));
            }

            const routeName = mode === 'enroll' ? 'hr.attendance.face.enroll' : 'hr.attendance.face.verify';
            const payload: Record<string, unknown> = {
                descriptor: Array.from(descriptor),
                image,
            };
            if (mode === 'verify') payload.action = action;

            const response = await fetch(route(routeName), {
                method: 'POST',
                credentials: 'same-origin',
                headers: {
                    Accept: 'application/json',
                    'Content-Type': 'application/json',
                    'X-CSRF-TOKEN': csrfToken,
                },
                body: JSON.stringify(payload),
            });
            status = response.status;

            const result = await readFaceApiSuccess(response, {
                failed: t('Face verification failed.'),
                unexpected: t(
                    'The attendance service returned an unexpected response. Refresh the page and sign in again.',
                ),
            });

            setMessage(result.message || (mode === 'enroll' ? t('Face profile saved.') : t('Face verified.')));
            onSuccess(result);
        } catch (err) {
            const message = err instanceof Error ? err.message : t('Face verification failed.');
            setError(message);
            // A 403 means this network is not allowed; retrying will not help until it changes.
            if (status !== 403 && !/network|work-area/i.test(message)) {
                rearmAutoSubmit();
            }
        } finally {
            submittingRef.current = false;
            setIsProcessing(false);
        }
    };

    submitRef.current = submit;

    const title = mode === 'enroll' ? t('Register your face') : t('Verify with your face');

    return (
        <Dialog open={open} onOpenChange={(value) => { if (!value) onClose(); }}>
            <DialogContent className="max-w-md">
                <DialogHeader>
                    <DialogTitle className="flex items-center gap-2">
                        <ScanFace className="h-5 w-5 text-primary" />
                        {title}
                    </DialogTitle>
                    <DialogDescription>
                        {mode === 'enroll'
                            ? t('Center your face in the frame and hold still. It saves automatically once your face is steady. Your face data stays on this server and is never sent to third parties.')
                            : t('Look at the camera and hold still. It verifies automatically once your face is steady and then records your attendance.')}
                    </DialogDescription>
                </DialogHeader>

                <div className="relative overflow-hidden rounded-xl border bg-black/90">
                    <video
                        ref={videoRef}
                        autoPlay
                        muted
                        playsInline
                        className="h-64 w-full scale-x-[-1] object-cover"
                    />
                    <canvas
                        ref={canvasRef}
                        className="pointer-events-none absolute inset-0 h-full w-full scale-x-[-1] object-cover"
                    />
                    {isPreparing && (
                        <div className="absolute inset-0 flex flex-col items-center justify-center gap-2 bg-black/60 text-white">
                            <Loader2 className="h-6 w-6 animate-spin" />
                            <span className="text-xs">{t('Starting camera...')}</span>
                        </div>
                    )}
                    {!isPreparing && !error && (
                        <div className={`absolute left-3 top-3 flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium ${faceDetected ? 'bg-emerald-500 text-white' : 'bg-amber-500 text-white'}`}>
                            <Camera className="h-3.5 w-3.5" />
                            {faceDetected
                                ? isProcessing
                                    ? t('Saving...')
                                    : t('Face detected — hold still')
                                : t('Searching for face...')}
                        </div>
                    )}
                </div>

                {error && (
                    <p className="rounded-md bg-red-50 px-3 py-2 text-sm text-red-700 dark:bg-red-950/40 dark:text-red-300">
                        {error}
                    </p>
                )}
                {message && (
                    <p className="flex items-center gap-2 rounded-md bg-emerald-50 px-3 py-2 text-sm text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300">
                        <CheckCircle2 className="h-4 w-4" /> {message}
                    </p>
                )}

                <div className="flex items-center justify-between gap-3">
                    <p className="flex items-center gap-1.5 text-xs text-muted-foreground">
                        <ShieldCheck className="h-3.5 w-3.5" />
                        {t('Processed in your browser')}
                    </p>
                    <div className="flex gap-2">
                        <Button variant="outline" onClick={onClose} disabled={isProcessing}>
                            {t('Cancel')}
                        </Button>
                        <Button onClick={submit} disabled={isPreparing || isProcessing || !faceDetected}>
                            {isProcessing && <Loader2 className="mr-2 h-4 w-4 animate-spin" />}
                            {mode === 'enroll' ? t('Save face') : t('Verify')}
                        </Button>
                    </div>
                </div>
            </DialogContent>
        </Dialog>
    );
}
