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

type FaceApi = typeof import('@vladmandic/face-api');

const MODEL_URL = '/models/face-api';

let faceApiPromise: Promise<FaceApi> | null = null;

const getFaceApi = (): Promise<FaceApi> => {
    if (!faceApiPromise) {
        faceApiPromise = (async () => {
            const faceapi = await import('@vladmandic/face-api');

            // The bundled tfjs runtime must have a backend selected and be fully
            // initialized before any model is loaded or any tensor op runs.
            const tf = (faceapi as unknown as {
                tf?: {
                    setBackend: (name: string) => Promise<boolean>;
                    ready: () => Promise<void>;
                };
            }).tf;

            if (tf) {
                let ready = false;
                for (const backend of ['webgl', 'cpu']) {
                    try {
                        if (await tf.setBackend(backend)) {
                            await tf.ready();
                            ready = true;
                            break;
                        }
                    } catch {
                        // Try the next backend.
                    }
                }
                if (!ready) {
                    await tf.ready();
                }
            }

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
                    } else {
                        latestDescriptor.current = null;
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
            stopCamera();
            return;
        }

        let cancelled = false;
        setError(null);
        setMessage(null);
        setIsPreparing(true);

        const boot = async () => {
            try {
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
                const friendly = /permission|denied|notallowed/i.test(raw)
                    ? t('Camera permission was denied. Allow camera access and try again.')
                    : /secure|https/i.test(raw)
                        ? t('Camera access requires HTTPS (or localhost).')
                        : raw;
                setError(friendly);
            } finally {
                if (!cancelled) setIsPreparing(false);
            }
        };

        boot();

        return () => {
            cancelled = true;
            stopCamera();
        };
    }, [open, startDetectionLoop, stopCamera, t]);

    const submit = async () => {
        const descriptor = latestDescriptor.current;
        if (!descriptor) {
            setError(t('No face detected. Look directly at the camera.'));
            return;
        }

        const image = captureImage();
        if (!image) {
            setError(t('Could not capture the camera image. Please try again.'));
            return;
        }

        setIsProcessing(true);
        setError(null);
        setMessage(null);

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

            const result = await response.json().catch(() => ({}));
            if (!response.ok) {
                throw new Error(result.message || t('Face verification failed.'));
            }

            setMessage(result.message || (mode === 'enroll' ? t('Face profile saved.') : t('Face verified.')));
            onSuccess(result);
        } catch (err) {
            setError(err instanceof Error ? err.message : t('Face verification failed.'));
        } finally {
            setIsProcessing(false);
        }
    };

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
                            ? t('Center your face in the frame and click Save. Your face data stays on this server and is never sent to third parties.')
                            : t('Look at the camera and click Verify to confirm it is you before recording attendance.')}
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
                            {faceDetected ? t('Face detected') : t('Searching for face...')}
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
