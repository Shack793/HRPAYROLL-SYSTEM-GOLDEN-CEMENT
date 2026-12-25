import React, { useState, useEffect } from 'react';
import { PageTemplate } from '@/components/page-template';
import {
  RefreshCw, Bell, Users, Trophy, AlertTriangle, MessageSquareWarning,
  Clock, ChevronRight, ArrowUpRight, LogIn, LogOut,
  Fingerprint, ScanFace, Utensils, FileText,
} from 'lucide-react';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { useTranslation } from 'react-i18next';
import { usePage, router, Link } from '@inertiajs/react';
import { toast } from '@/components/custom-toast';
import { hasPermission } from '@/utils/authorization';
import UserInitials from '@/components/user-initials';
import FaceVerificationDialog from '@/components/face-verification-dialog';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';

type MealMenuOption = {
  id: number;
  name: string;
  description: string | null;
  image_url: string | null;
};

interface EmployeeDashboardData {
  stats: {
    totalAwards: number;
    totalWarnings: number;
    totalComplaints: number;
  };
  recentActivities: {
    announcements: Array<any>;
    meetings: Array<any>;
  };
  shifts: Array<any>;
  attendancePolicies: Array<any>;
  todayAttendance: any;
  mealMenus?: MealMenuOption[];
  mealSelection?: { selection_type: 'menu' | 'none'; menu_id: number | null; menu_name: string | null } | null;
  mealSelectionRequired?: boolean;
  activeBreak: { started_at: string } | null;
  completedBreakSeconds?: number;
  breakAllowanceHours?: number;
  breakVarianceMinutes?: number;
  currentTime: string;
  employeeShift: any;
  userType: string;
}

export default function EmployeeDashboard({ dashboardData }: { dashboardData: EmployeeDashboardData }) {
  const { t } = useTranslation();
  const { auth } = usePage().props as any;
  const permissions = auth?.permissions || [];
  const [mounted, setMounted] = useState(false);
  const [primaryColor, setPrimaryColor] = useState('#3b82f6');
  const [isClockedIn, setIsClockedIn] = useState(false);
  const [clockInTime, setClockInTime] = useState<string | null>(null);
  const [clockOutTime, setClockOutTime] = useState<string | null>(null);
  const [activeBreak, setActiveBreak] = useState(dashboardData?.activeBreak ?? null);
  const [timerNow, setTimerNow] = useState(Date.now());
  const [hasBiometricPasskey, setHasBiometricPasskey] = useState(false);
  const [isRegisteringPasskey, setIsRegisteringPasskey] = useState(false);
  const [isMealDialogOpen, setIsMealDialogOpen] = useState(false);
  const [selectedMealMenuId, setSelectedMealMenuId] = useState<number | null>(null);
  const [isSubmittingMealChoice, setIsSubmittingMealChoice] = useState(false);
  const [hasFaceProfile, setHasFaceProfile] = useState(false);
  const [faceNetwork, setFaceNetwork] = useState<{ mode: 'any' | 'allowlist'; allowed: boolean; ip: string }>({
    mode: 'any',
    allowed: true,
    ip: '',
  });
  const [verificationMethod, setVerificationMethod] = useState<'face' | 'device'>('face');
  const [faceDialog, setFaceDialog] = useState<{
    open: boolean;
    mode: 'enroll' | 'verify';
    action: 'clock-in' | 'clock-out';
    continueAfterEnroll: boolean;
  }>({ open: false, mode: 'enroll', action: 'clock-in', continueAfterEnroll: false });

  useEffect(() => {
    setMounted(true);
    const raw = getComputedStyle(document.documentElement).getPropertyValue('--theme-color').trim();
    if (raw) setPrimaryColor(raw);

    const attendance = dashboardData?.todayAttendance;
    if (attendance) {
      if (attendance.clock_in) {
        setClockInTime(window.appSettings?.formatTime(attendance.clock_in) || attendance.clock_in);
        setIsClockedIn(!attendance.clock_out);
      } else {
        setClockInTime(null);
        setIsClockedIn(false);
      }
      if (attendance.clock_out) {
        setClockOutTime(window.appSettings?.formatTime(attendance.clock_out) || attendance.clock_out);
      } else {
        setClockOutTime(null);
      }
    } else {
      setClockInTime(null);
      setClockOutTime(null);
      setIsClockedIn(false);
    }

    const checkAutoClockOut = () => {
      const shift = dashboardData?.employeeShift;
      const att = dashboardData?.todayAttendance;
      if (shift && att?.clock_in && !att?.clock_out && isClockedIn) {
        const currentTimezone = window.appSettings?.timezone || 'UTC';
        try {
          const formatter = new Intl.DateTimeFormat('en-US', {
            timeZone: currentTimezone,
            hour: '2-digit',
            minute: '2-digit',
            second: '2-digit',
            hourCycle: 'h23',
          });
          const parts = formatter.formatToParts(new Date());
          const h = parts.find(p => p.type === 'hour')?.value || '00';
          const m = parts.find(p => p.type === 'minute')?.value || '00';
          const s = parts.find(p => p.type === 'second')?.value || '00';

          const shiftEnd = new Date(`1970-01-01T${shift.end_time}`);
          const cur = new Date(`1970-01-01T${h}:${m}:${s}`);
          if (cur > shiftEnd) window.location.reload();
        } catch (e) {
          console.error('Error in checkAutoClockOut timezone format:', e);
        }
      }
    };
    const interval = setInterval(checkAutoClockOut, 60000);
    return () => clearInterval(interval);
  }, [dashboardData, isClockedIn]);

  useEffect(() => {
    setActiveBreak(dashboardData?.activeBreak ?? null);
  }, [dashboardData?.activeBreak]);

  useEffect(() => {
    if (dashboardData?.mealSelectionRequired && dashboardData.mealMenus?.length) {
      setSelectedMealMenuId(dashboardData.mealSelection?.menu_id ?? dashboardData.mealMenus[0].id);
      setIsMealDialogOpen(true);
    } else if (dashboardData?.mealSelection) {
      setIsMealDialogOpen(false);
    }
  }, [dashboardData?.mealSelectionRequired, dashboardData?.mealSelection?.selection_type, dashboardData?.mealSelection?.menu_id]);

  useEffect(() => {
    if (!activeBreak) return;

    setTimerNow(Date.now());
    const interval = setInterval(() => setTimerNow(Date.now()), 1000);
    return () => clearInterval(interval);
  }, [activeBreak?.started_at]);

  const formatBreakDuration = (seconds: number) => {
    const safeSeconds = Math.max(0, Math.floor(seconds));
    const hours = Math.floor(safeSeconds / 3600);
    const minutes = Math.floor((safeSeconds % 3600) / 60);
    const remainingSeconds = safeSeconds % 60;
    return `${String(hours).padStart(2, '0')}:${String(minutes).padStart(2, '0')}:${String(remainingSeconds).padStart(2, '0')}`;
  };

  const activeBreakStart = activeBreak ? Date.parse(activeBreak.started_at) : NaN;
  const activeBreakSeconds = Number.isFinite(activeBreakStart)
    ? Math.max(0, Math.floor((timerNow - activeBreakStart) / 1000))
    : 0;
  const totalBreakSeconds = Math.max(0, Number(dashboardData.completedBreakSeconds) || 0) + activeBreakSeconds;
  const breakAllowanceSeconds = Math.max(0, Number(dashboardData.breakAllowanceHours ?? 1) * 3600);
  const breakVarianceSeconds = Math.max(0, Number(dashboardData.breakVarianceMinutes ?? 15) * 60);
  const isBreakOverAllowance = Math.floor(totalBreakSeconds / 60)
    > Math.floor(breakAllowanceSeconds / 60) + Math.floor(breakVarianceSeconds / 60);

  const submitBreakAction = (action: 'start' | 'resume') => {
    router.post(route(`hr.attendance.break.${action}`), {}, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) toast.success(t(flash.success));
        else if (flash?.error) toast.error(t(flash.error));
        router.reload({ only: ['dashboardData'] });
      },
      onError: () => toast.error(t('Unable to update your break. Please try again.')),
    });
  };

  useEffect(() => {
    let active = true;
    fetch(route('hr.attendance.webauthn.status'), {
      headers: { Accept: 'application/json' },
      credentials: 'same-origin',
    })
      .then(async (response) => {
        if (!response.ok) throw new Error(t('Could not load device biometric status.'));
        return response.json();
      })
      .then((result) => {
        if (active) setHasBiometricPasskey(Boolean(result.hasPasskey));
      })
      .catch((error) => {
        console.error('Failed to load attendance passkey status:', error);
        if (active) toast.error(t('Could not load device biometric status.'));
      });

    return () => {
      active = false;
    };
  }, [t]);

  useEffect(() => {
    let active = true;
    fetch(route('hr.attendance.face.status'), {
      headers: { Accept: 'application/json' },
      credentials: 'same-origin',
    })
      .then(async (response) => {
        if (!response.ok) throw new Error(t('Could not load face profile status.'));
        return response.json();
      })
      .then((result) => {
        if (!active) return;
        setHasFaceProfile(Boolean(result.enrolled));
        setFaceNetwork({
          mode: result.networkMode === 'allowlist' ? 'allowlist' : 'any',
          allowed: result.networkAllowed !== false,
          ip: String(result.ip ?? ''),
        });
      })
      .catch((error) => {
        console.error('Failed to load attendance face status:', error);
      });

    return () => {
      active = false;
    };
  }, [t]);

  const decodeBase64Url = (value: string): ArrayBuffer => {
    const base64 = value.replace(/-/g, '+').replace(/_/g, '/');
    const binary = window.atob(base64.padEnd(Math.ceil(base64.length / 4) * 4, '='));
    const bytes = new Uint8Array(binary.length);
    for (let index = 0; index < binary.length; index += 1) {
      bytes[index] = binary.charCodeAt(index);
    }
    return bytes.buffer;
  };

  const encodeBase64Url = (value: ArrayBuffer): string => {
    const bytes = new Uint8Array(value);
    let binary = '';
    for (const byte of bytes) binary += String.fromCharCode(byte);
    return window.btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
  };

  const sendBiometricRequest = async (routeName: string, payload?: object) => {
    const csrfToken = document.querySelector<HTMLMetaElement>('meta[name="csrf-token"]')?.content;
    if (!csrfToken) throw new Error(t('Unable to verify this request. Refresh the page and try again.'));

    const response = await fetch(route(routeName), {
      method: 'POST',
      credentials: 'same-origin',
      headers: {
        Accept: 'application/json',
        'Content-Type': 'application/json',
        'X-CSRF-TOKEN': csrfToken,
      },
      body: JSON.stringify(payload || {}),
    });
    const result = await response.json();
    if (!response.ok) throw new Error(result.message || t('Device biometric verification failed.'));
    return result;
  };

  const ensurePlatformAuthenticator = async () => {
    if (!window.isSecureContext || !window.PublicKeyCredential || !navigator.credentials) {
      throw new Error(t('Device biometrics require a supported browser and a secure HTTPS connection.'));
    }
    if (typeof PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable !== 'function'
      || !await PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable()) {
      throw new Error(t('No supported platform passkey is available. Set up Windows Hello, Touch ID, or a device passkey and try again.'));
    }
  };

  const registerBiometricPasskey = async () => {
    setIsRegisteringPasskey(true);
    try {
      await ensurePlatformAuthenticator();
      const options = await sendBiometricRequest('hr.attendance.webauthn.registration-options');
      const publicKey: PublicKeyCredentialCreationOptions = {
        ...options.publicKey,
        challenge: decodeBase64Url(options.publicKey.challenge),
        user: {
          ...options.publicKey.user,
          id: decodeBase64Url(options.publicKey.user.id),
        },
        excludeCredentials: (options.publicKey.excludeCredentials || []).map((credential: any) => ({
          ...credential,
          id: decodeBase64Url(credential.id),
        })),
      };
      const credential = await navigator.credentials.create({ publicKey });
      if (!(credential instanceof PublicKeyCredential)
        || !(credential.response instanceof AuthenticatorAttestationResponse)) {
        throw new Error(t('The device did not return a valid passkey.'));
      }

      const result = await sendBiometricRequest('hr.attendance.webauthn.register', {
        id: credential.id,
        rawId: encodeBase64Url(credential.rawId),
        response: {
          clientDataJSON: encodeBase64Url(credential.response.clientDataJSON),
          attestationObject: encodeBase64Url(credential.response.attestationObject),
        },
      });
      setHasBiometricPasskey(true);
      toast.success(t(result.message || 'Device biometric passkey registered.'));
    } catch (error) {
      toast.error(error instanceof Error ? t(error.message) : t('Could not register device biometrics.'));
    } finally {
      setIsRegisteringPasskey(false);
    }
  };

  const verifyAttendanceWithBiometric = async (action: 'clock-in' | 'clock-out') => {
    await ensurePlatformAuthenticator();
    if (!hasBiometricPasskey) {
      throw new Error(t('Register a device biometric passkey before clocking attendance.'));
    }

    const options = await sendBiometricRequest('hr.attendance.webauthn.assertion-options', { action });
    const publicKey: PublicKeyCredentialRequestOptions = {
      ...options.publicKey,
      challenge: decodeBase64Url(options.publicKey.challenge),
      allowCredentials: (options.publicKey.allowCredentials || []).map((credential: any) => ({
        ...credential,
        id: decodeBase64Url(credential.id),
      })),
    };
    const credential = await navigator.credentials.get({ publicKey });
    if (!(credential instanceof PublicKeyCredential)
      || !(credential.response instanceof AuthenticatorAssertionResponse)) {
      throw new Error(t('The device did not return a valid biometric assertion.'));
    }

    await sendBiometricRequest('hr.attendance.webauthn.verify', {
      id: credential.id,
      rawId: encodeBase64Url(credential.rawId),
      response: {
        clientDataJSON: encodeBase64Url(credential.response.clientDataJSON),
        authenticatorData: encodeBase64Url(credential.response.authenticatorData),
        signature: encodeBase64Url(credential.response.signature),
        userHandle: credential.response.userHandle ? encodeBase64Url(credential.response.userHandle) : null,
      },
    });
  };

  const submitClockIn = () => {
    toast.loading(t('Clocking in...'));
    router.post(route('hr.attendance.clock-in'), { employee_id: auth.user.id }, {
      onSuccess: (page) => {
        toast.dismiss();
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) {
          const att = (page.props as any).dashboardData?.todayAttendance;
          if (att) {
            setIsClockedIn(!att.clock_out);
            if (att.clock_in) {
              setClockInTime(window.appSettings?.formatTime(att.clock_in) || att.clock_in);
            }
          }
          toast.success(t(flash.success));
        } else {
          toast.error(t(flash?.error || 'Failed to clock in'));
        }
      },
      onError: (errors) => {
        toast.dismiss();
        const error = Object.values(errors)[0];
        toast.error(t(typeof error === 'string' ? error : 'Failed to clock in. Please try again.'));
      },
    });
  };

  const submitClockOut = () => {
    toast.loading(t('Clocking out...'));
    router.post(route('hr.attendance.clock-out'), { employee_id: auth.user.id }, {
      onSuccess: (page) => {
        toast.dismiss();
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) {
          setIsClockedIn(false);
          setActiveBreak(null);
          const att = (page.props as any).dashboardData?.todayAttendance;
          if (att && att.clock_out) {
            setClockOutTime(window.appSettings?.formatTime(att.clock_out) || att.clock_out);
          }
          toast.success(t(flash.success));
        } else {
          toast.error(t(flash?.error || 'Failed to clock out'));
        }
      },
      onError: (errors) => {
        toast.dismiss();
        const error = Object.values(errors)[0];
        toast.error(t(typeof error === 'string' ? error : 'Failed to clock out. Please try again.'));
      },
    });
  };

  const openMealSelection = () => {
    setSelectedMealMenuId(dashboardData.mealSelection?.menu_id ?? dashboardData.mealMenus?.[0]?.id ?? null);
    setIsMealDialogOpen(true);
  };

  // The sidebar's Meal Menus link (?meal=menu) opens today's menu straight away when the chef has posted one.
  const pageUrl = usePage().url;
  useEffect(() => {
    if (new URLSearchParams(window.location.search).get('meal') === 'menu' && dashboardData?.mealMenus?.length) {
      openMealSelection();
    }
  }, [pageUrl]);

  const submitMealChoice = (selectionType: 'menu' | 'none') => {
    if (selectionType === 'menu' && !selectedMealMenuId) {
      toast.error(t('Choose a menu first.'));
      return;
    }

    setIsSubmittingMealChoice(true);
    router.post(route('hr.meal-selections.store'), {
      selection_type: selectionType,
      meal_menu_id: selectionType === 'menu' ? selectedMealMenuId : null,
    }, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) {
          setIsMealDialogOpen(false);
          toast.success(t(flash.success));
        } else if (flash?.error) {
          toast.error(t(flash.error));
        }
      },
      onError: (errors) => {
        const message = Object.values(errors)[0];
        toast.error(t(typeof message === 'string' ? message : 'Unable to save your meal choice. Please try again.'));
      },
      onFinish: () => setIsSubmittingMealChoice(false),
    });
  };

  const openFaceDialog = (
    mode: 'enroll' | 'verify',
    action: 'clock-in' | 'clock-out',
    continueAfterEnroll = false,
  ) => {
    setFaceDialog({ open: true, mode, action, continueAfterEnroll });
  };

  const handleFaceSuccess = () => {
    const { mode, action, continueAfterEnroll } = faceDialog;
    setFaceDialog((prev) => ({ ...prev, open: false }));

    if (mode === 'enroll') {
      setHasFaceProfile(true);
      toast.success(t('Face profile saved.'));
      if (continueAfterEnroll) {
        window.setTimeout(
          () => setFaceDialog({ open: true, mode: 'verify', action, continueAfterEnroll: false }),
          600,
        );
      }
      return;
    }

    if (action === 'clock-in') {
      submitClockIn();
    } else {
      submitClockOut();
    }
  };

  const faceNetworkReady = () => {
    if (faceNetwork.allowed) return true;
    toast.error(t('Connect to an allowed work-area network to clock in with your face.'));
    return false;
  };

  const handleClockIn = async () => {
    if (verificationMethod === 'face') {
      if (!faceNetworkReady()) return;
      if (!hasFaceProfile) {
        toast.error(t('Register your face before clocking in.'));
        openFaceDialog('enroll', 'clock-in', true);
        return;
      }
      openFaceDialog('verify', 'clock-in');
      return;
    }

    try {
      toast.loading(t('Verify with your device biometric...'));
      await verifyAttendanceWithBiometric('clock-in');
      toast.dismiss();
    } catch (error) {
      toast.dismiss();
      toast.error(error instanceof Error ? t(error.message) : t('Biometric verification failed.'));
      return;
    }

    submitClockIn();
  };

  const handleClockOut = async () => {
    if (verificationMethod === 'face') {
      if (!faceNetworkReady()) return;
      if (!hasFaceProfile) {
        toast.error(t('Register your face before clocking out.'));
        openFaceDialog('enroll', 'clock-out', true);
        return;
      }
      openFaceDialog('verify', 'clock-out');
      return;
    }

    try {
      toast.loading(t('Verify with your device biometric...'));
      await verifyAttendanceWithBiometric('clock-out');
      toast.dismiss();
    } catch (error) {
      toast.dismiss();
      toast.error(error instanceof Error ? t(error.message) : t('Biometric verification failed.'));
      return;
    }

    submitClockOut();
  };

  const pageActions = [
    {
      label: t('Refresh'),
      icon: <RefreshCw className="h-4 w-4" />,
      variant: 'outline' as const,
      onClick: () => window.location.reload(),
    },
  ];

  const stats = dashboardData?.stats || { totalAwards: 0, totalWarnings: 0, totalComplaints: 0 };
  const recentActivities = dashboardData?.recentActivities || { announcements: [], meetings: [] };
  const mealMenus = dashboardData?.mealMenus || [];
  const selectedMealMenu = mealMenus.find((menu) => menu.id === selectedMealMenuId) || null;
  const hasClockedInToday = Boolean(dashboardData?.todayAttendance?.clock_in);

  const greeting = () => {
    const h = new Date().getHours();
    if (h < 12) return t('Good morning');
    if (h < 17) return t('Good afternoon');
    return t('Good evening');
  };

  const fadeUp = (delay = 0) =>
    `transition-all duration-700 ${mounted ? 'opacity-100 translate-y-0' : 'opacity-0 translate-y-4'}`
    + (delay ? ` delay-${delay}` : '');

  const getStatusColor = (status: string) => {
    const colors: Record<string, string> = {
      approved: 'bg-green-50 text-green-700 ring-green-600/20',
      pending: 'bg-yellow-50 text-yellow-700 ring-yellow-600/20',
      rejected: 'bg-red-50 text-red-700 ring-red-600/20',
      Scheduled: 'bg-blue-50 text-blue-700 ring-blue-600/20',
      'In Progress': 'bg-yellow-50 text-yellow-800 ring-yellow-600/20',
      Completed: 'bg-green-50 text-green-700 ring-green-600/20',
      Cancelled: 'bg-red-50 text-red-700 ring-red-600/10',
    };
    return colors[status] || 'bg-surface-2 text-foreground ring-gray-600/20';
  };

  return (
    <PageTemplate
      title={t('Dashboard')}
      url="/dashboard"
      actions={pageActions}
      description={t('Your personal overview — attendance, announcements and meetings.')}
    >
      <style>{`
        @keyframes waterWave {
          0%   { transform: translateX(0); }
          50%  { transform: translateX(-25%); }
          100% { transform: translateX(0); }
        }
        .animate-water-wave-1 { animation: waterWave 4s ease-in-out infinite; will-change: transform; }
        .animate-water-wave-2 { animation: waterWave 6s ease-in-out infinite reverse; will-change: transform; }
        .animate-water-wave-3 { animation: waterWave 8s ease-in-out infinite; will-change: transform; }
        @keyframes handWave {
          0%   { transform: rotate(0deg); }
          10%  { transform: rotate(18deg); }
          20%  { transform: rotate(-8deg); }
          30%  { transform: rotate(18deg); }
          40%  { transform: rotate(-4deg); }
          50%  { transform: rotate(12deg); }
          60%  { transform: rotate(0deg); }
          100% { transform: rotate(0deg); }
        }
        .animate-hand-wave { animation: handWave 2.2s ease-in-out infinite; transform-origin: 70% 70%; display: inline-block; }
      `}</style>
      <div className="space-y-6">

        {/* ── Greeting Banner ── */}
        <div className={`group relative overflow-hidden rounded-2xl bg-ink dark:bg-surface-3 px-6 py-5 flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between ${fadeUp(0)}`}>
          {/* bg orbs */}
          <span className="pointer-events-none absolute -top-10 -left-10 w-48 h-48 rounded-full bg-emerald-500/10 blur-2xl animate-pulse" style={{ animationDuration: '4s' }} />
          <span className="pointer-events-none absolute -bottom-10 right-0 w-56 h-56 rounded-full bg-blue-500/10 blur-2xl animate-pulse" style={{ animationDuration: '5s', animationDelay: '1.5s' }} />
          <span className="pointer-events-none absolute top-1/2 left-1/2 -translate-x-1/2 -translate-y-1/2 w-40 h-40 rounded-full bg-violet-500/5 blur-2xl animate-pulse" style={{ animationDuration: '6s', animationDelay: '0.8s' }} />
          {/* glowing dots */}
          <span className="pointer-events-none absolute top-4 left-1/3 w-1.5 h-1.5 rounded-full bg-emerald-400/80 shadow-[0_0_6px_2px_rgba(52,211,153,0.6)] animate-ping" style={{ animationDuration: '3s' }} />
          <span className="pointer-events-none absolute bottom-4 left-1/4 w-1 h-1 rounded-full bg-blue-400/70 shadow-[0_0_4px_2px_rgba(96,165,250,0.5)] animate-ping" style={{ animationDuration: '4s', animationDelay: '1s' }} />
          <span className="pointer-events-none absolute top-3 right-1/4 w-1.5 h-1.5 rounded-full bg-violet-400/70 shadow-[0_0_6px_2px_rgba(167,139,250,0.5)] animate-ping" style={{ animationDuration: '3.5s', animationDelay: '0.5s' }} />
          <span className="pointer-events-none absolute bottom-3 right-1/3 w-1 h-1 rounded-full bg-emerald-300/80 shadow-[0_0_4px_2px_rgba(110,231,183,0.5)] animate-ping" style={{ animationDuration: '2.8s', animationDelay: '1.8s' }} />
          {/* water wave layers at bottom */}
          <div className="pointer-events-none absolute bottom-0 left-0 w-full overflow-hidden" style={{ height: '40px' }}>
            <div className="absolute bottom-0 left-0 w-[200%] animate-water-wave-1">
              <svg viewBox="0 0 2400 40" preserveAspectRatio="none" className="w-full h-[40px]">
                <path fill="rgba(52,211,153,0.12)" d="M0,20 C150,38 350,0 600,20 C850,38 1050,0 1200,20 C1350,38 1550,0 1800,20 C2050,38 2250,0 2400,20 L2400,40 L0,40 Z" />
              </svg>
            </div>
            <div className="absolute bottom-0 left-0 w-[200%] animate-water-wave-2">
              <svg viewBox="0 0 2400 40" preserveAspectRatio="none" className="w-full h-[40px]">
                <path fill="rgba(96,165,250,0.09)" d="M0,26 C200,10 400,38 600,22 C800,8 1000,36 1200,24 C1400,10 1600,38 1800,22 C2000,8 2200,36 2400,24 L2400,40 L0,40 Z" />
              </svg>
            </div>
            <div className="absolute bottom-0 left-0 w-[200%] animate-water-wave-3">
              <svg viewBox="0 0 2400 40" preserveAspectRatio="none" className="w-full h-[40px]">
                <path fill="rgba(167,139,250,0.07)" d="M0,30 C300,14 500,38 700,28 C900,16 1100,38 1200,28 C1400,14 1600,38 1900,28 C2100,16 2300,38 2400,28 L2400,40 L0,40 Z" />
              </svg>
            </div>
          </div>
          <div className="group-hover:translate-x-2 transition-transform duration-300 min-w-0">
            <p className="text-muted-foreground text-sm mb-0.5">{greeting()},</p>
            <div className="flex items-center gap-2">
              <h2 className="text-white text-xl sm:text-2xl font-bold truncate group-hover:text-emerald-300 transition-colors duration-300">
                {auth?.user?.name ?? 'Employee'}
              </h2>
              <span className="animate-hand-wave text-2xl sm:text-3xl select-none">👋</span>
            </div>
            <p className="text-muted-foreground text-xs mt-1 hidden sm:block group-hover:text-slate-300 transition-colors duration-300">
              {t("Here's your personal overview for today.")}
            </p>
            <div className="flex items-center gap-3 mt-3">
              <div className="flex items-center gap-1.5">
                <div className="w-2 h-2 bg-emerald-400/70 rounded-full animate-bounce" style={{ animationDelay: '0ms', animationDuration: '1.2s' }} />
                <div className="w-2 h-2 bg-emerald-300/50 rounded-full animate-bounce" style={{ animationDelay: '150ms', animationDuration: '1.2s' }} />
                <div className="w-2 h-2 bg-emerald-400 rounded-full animate-bounce" style={{ animationDelay: '300ms', animationDuration: '1.2s' }} />
              </div>
              <span className="text-emerald-400 font-semibold text-sm group-hover:scale-105 transition-transform duration-200">
                {isClockedIn ? t('Currently clocked in') : clockInTime ? t('Clocked out') : t('Not clocked in yet')}
              </span>
            </div>
          </div>
          {/* Shift info pill */}
          {dashboardData?.employeeShift && (
            <div className="flex items-center gap-2 shrink-0">
              <div className="rounded-xl bg-white/10 px-4 py-2.5 text-center hover:bg-white/15 hover:scale-105 transition-all duration-300">
                <p className="text-white text-sm font-bold leading-tight">{dashboardData.employeeShift.name}</p>
                <p className="text-muted-foreground text-[11px]">{dashboardData.employeeShift.start_time} - {dashboardData.employeeShift.end_time}</p>
              </div>
            </div>
          )}
        </div>

        {/* ── KPI Cards ── */}
        <div className={`grid grid-cols-1 gap-3 sm:grid-cols-3 ${fadeUp(100)}`}>

          {/* Awards */}
          <Card className="h-full border border-emerald-200 dark:border-emerald-900/50 shadow-sm bg-emerald-50 dark:bg-emerald-950/30 hover:shadow-md hover:-translate-y-0.5 transition-all duration-200">
            <CardContent className="relative overflow-hidden p-5">
              <div className="flex items-center gap-3">
                <div className="rounded-xl bg-emerald-100 dark:bg-emerald-900/60 p-2.5 shrink-0">
                  <Trophy className="h-5 w-5 text-emerald-600 dark:text-emerald-400" />
                </div>
                <div className="min-w-0">
                  <p className="text-emerald-700 dark:text-emerald-400 text-xs mb-0.5">{t('Total Awards')}</p>
                  <p className="text-emerald-900 dark:text-emerald-100 text-2xl font-bold tracking-tight">{stats.totalAwards}</p>
                  <p className="text-emerald-600 dark:text-emerald-500 text-[11px] mt-0.5">{t('recognitions received')}</p>
                </div>
              </div>
            </CardContent>
          </Card>

          {/* Warnings */}
          <Card className="h-full border border-amber-200 dark:border-amber-900/50 shadow-sm bg-amber-50 dark:bg-amber-950/30 hover:shadow-md hover:-translate-y-0.5 transition-all duration-200">
            <CardContent className="relative overflow-hidden p-5">
              <div className="flex items-center gap-3">
                <div className="rounded-xl bg-amber-100 dark:bg-amber-900/50 p-2.5 shrink-0">
                  <AlertTriangle className="h-5 w-5 text-amber-600 dark:text-amber-400" />
                </div>
                <div className="min-w-0">
                  <p className="text-amber-700 dark:text-amber-400 text-xs mb-0.5">{t('Total Warnings')}</p>
                  <p className="text-amber-900 dark:text-amber-100 text-2xl font-bold tracking-tight">{stats.totalWarnings}</p>
                  <p className="text-amber-600 dark:text-amber-500 text-[11px] mt-0.5">{t('issued to you')}</p>
                </div>
              </div>
            </CardContent>
          </Card>

          {/* Complaints */}
          <Card className="h-full border border-red-200 dark:border-red-900/50 shadow-sm bg-red-50 dark:bg-red-950/30 hover:shadow-md hover:-translate-y-0.5 transition-all duration-200">
            <CardContent className="relative overflow-hidden p-5">
              <div className="flex items-center gap-3">
                <div className="rounded-xl bg-red-100 dark:bg-red-900/50 p-2.5 shrink-0">
                  <MessageSquareWarning className="h-5 w-5 text-red-600 dark:text-red-400" />
                </div>
                <div className="min-w-0">
                  <p className="text-red-700 dark:text-red-400 text-xs mb-0.5">{t('Total Complaints')}</p>
                  <p className="text-red-900 dark:text-red-100 text-2xl font-bold tracking-tight">{stats.totalComplaints}</p>
                  <p className="text-red-600 dark:text-red-500 text-[11px] mt-0.5">{t('filed against you')}</p>
                </div>
              </div>
            </CardContent>
          </Card>

        </div>

        {/* ── Resignation shortcut ── */}
        <Card className={`border border-amber-200 shadow-sm dark:border-amber-900/50 dark:bg-card ${fadeUp(150)}`}>
          <CardContent className="flex flex-col gap-4 p-5 sm:flex-row sm:items-center sm:justify-between">
            <div className="flex items-center gap-3">
              <div className="rounded-xl bg-amber-100 p-3 dark:bg-amber-900/40">
                <FileText className="h-5 w-5 text-amber-700 dark:text-amber-300" />
              </div>
              <div>
                <p className="font-semibold">{t('Resignation')}</p>
                <p className="text-sm text-muted-foreground">{t('Submit or track your resignation request.')}</p>
              </div>
            </div>
            <Button asChild variant="outline">
              <Link href={route('hr.resignations.index')}>{t('Open Resignations')}</Link>
            </Button>
          </CardContent>
        </Card>

        {/* ── Attendance Card ── */}
        {hasPermission(permissions, 'clock-in-out') && (
          <div className={fadeUp(200)}>
            <Card className="border border-border shadow-sm dark:bg-card overflow-hidden">
              <CardHeader className="pb-3 pt-5 px-5 border-b">
                <div className="flex items-center justify-between">
                  <div>
                    <CardTitle className="text-base font-semibold">{t('Attendance')}</CardTitle>
                    <p className="text-xs text-muted-foreground mt-0.5">{t('Verify attendance with your webcam or device biometrics')}</p>
                  </div>
                  <div className="rounded-xl bg-violet-100 dark:bg-violet-900/40 p-2">
                    <Clock className="h-4 w-4 text-violet-600 dark:text-violet-400" />
                  </div>
                </div>
              </CardHeader>
              <CardContent className="p-5">
                <div className="mb-4 flex justify-center">
                  <div className="inline-flex rounded-lg border border-border bg-muted p-0.5">
                    <button
                      type="button"
                      onClick={() => setVerificationMethod('face')}
                      className={`flex items-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-medium transition-colors ${verificationMethod === 'face' ? 'bg-background text-foreground shadow-sm' : 'text-muted-foreground hover:text-foreground'}`}
                    >
                      <ScanFace className="h-3.5 w-3.5" /> {t('Webcam face')}
                    </button>
                    <button
                      type="button"
                      onClick={() => setVerificationMethod('device')}
                      className={`flex items-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-medium transition-colors ${verificationMethod === 'device' ? 'bg-background text-foreground shadow-sm' : 'text-muted-foreground hover:text-foreground'}`}
                    >
                      <Fingerprint className="h-3.5 w-3.5" /> {t('Device biometric')}
                    </button>
                  </div>
                </div>
                <div className="flex flex-col sm:flex-row items-center gap-4">
                  {/* Clock In */}
                  <div className="flex-1 w-full rounded-xl bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-900/50 p-4 text-center">
                    <p className="text-xs text-emerald-600 dark:text-emerald-400 font-medium mb-1">{t('Clock In')}</p>
                    <p className="text-2xl font-bold text-emerald-800 dark:text-emerald-200">{clockInTime || '--:--'}</p>
                    <p className="text-[11px] text-emerald-600 dark:text-emerald-500 mt-1">{clockInTime ? t('Today') : t('Not clocked in')}</p>
                  </div>
                  {/* Buttons */}
                  <div className="flex flex-col gap-2 shrink-0">
                    {verificationMethod === 'device' ? (
                      <button
                        onClick={registerBiometricPasskey}
                        disabled={isRegisteringPasskey}
                        className="flex items-center gap-2 px-4 py-2 rounded-lg text-xs font-semibold transition-colors border border-violet-300 text-violet-700 hover:bg-violet-50 disabled:opacity-50 dark:border-violet-800 dark:text-violet-300 dark:hover:bg-violet-950/30"
                      >
                        <Fingerprint className="h-4 w-4" />
                        {isRegisteringPasskey
                          ? t('Registering device...')
                          : hasBiometricPasskey
                            ? t('Add another device')
                            : t('Register device biometric')}
                      </button>
                    ) : (
                      <button
                        onClick={() => openFaceDialog('enroll', isClockedIn ? 'clock-out' : 'clock-in')}
                        className="flex items-center gap-2 px-4 py-2 rounded-lg text-xs font-semibold transition-colors border border-violet-300 text-violet-700 hover:bg-violet-50 dark:border-violet-800 dark:text-violet-300 dark:hover:bg-violet-950/30"
                      >
                        <ScanFace className="h-4 w-4" />
                        {hasFaceProfile ? t('Update face profile') : t('Register your face')}
                      </button>
                    )}
                    <button
                      onClick={handleClockIn}
                      disabled={isClockedIn}
                      className={`flex items-center gap-2 px-5 py-2.5 rounded-lg text-sm font-semibold transition-all duration-200 shadow-sm ${isClockedIn ? 'bg-muted text-muted-foreground cursor-not-allowed' : 'bg-emerald-500 hover:bg-emerald-600 text-white hover:-translate-y-0.5 hover:shadow-md'}`}
                    >
                      <LogIn className="h-4 w-4" /> {t('Clock In')}
                    </button>
                    <button
                      onClick={handleClockOut}
                      disabled={!isClockedIn}
                      className={`flex items-center gap-2 px-5 py-2.5 rounded-lg text-sm font-semibold transition-all duration-200 shadow-sm ${!isClockedIn ? 'bg-muted text-muted-foreground cursor-not-allowed' : 'bg-red-500 hover:bg-red-600 text-white hover:-translate-y-0.5 hover:shadow-md'}`}
                    >
                      <LogOut className="h-4 w-4 rotate-180" /> {t('Clock Out')}
                    </button>
                    {isClockedIn && (
                      <button
                        onClick={() => submitBreakAction(activeBreak ? 'resume' : 'start')}
                        className="flex items-center justify-center gap-2 rounded-lg border border-amber-300 bg-amber-50 px-4 py-2 text-xs font-semibold text-amber-800 transition-colors hover:bg-amber-100 dark:border-amber-800 dark:bg-amber-950/30 dark:text-amber-200"
                      >
                        <Clock className="h-4 w-4" />
                        {activeBreak ? t('Resume Break') : t('Start Break')}
                      </button>
                    )}
                    {isClockedIn && (activeBreak || Number(dashboardData.completedBreakSeconds) > 0) && (
                      <div
                        role="status"
                        className={`rounded-lg border p-3 text-center ${isBreakOverAllowance
                          ? 'border-red-300 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/40 dark:text-red-300'
                          : 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/30 dark:text-amber-200'}`}
                      >
                        <p className="text-xs font-medium">{t('Break time today')}</p>
                        <p className="font-mono text-lg font-bold" aria-live="off">{formatBreakDuration(totalBreakSeconds)}</p>
                        <p className="text-[11px]">
                          {t('Paid allowance')}: {formatBreakDuration(breakAllowanceSeconds)}
                        </p>
                        <p className="text-[11px]">
                          {t('Grace variance')}: {dashboardData.breakVarianceMinutes ?? 15} {t('minutes')}
                        </p>
                        {isBreakOverAllowance && (
                          <p className="mt-1 text-[11px] font-semibold">
                            {t('Excess break time will be deducted during payroll.')}
                          </p>
                        )}
                      </div>
                    )}
                  </div>
                  {/* Clock Out */}
                  <div className="flex-1 w-full rounded-xl bg-red-50 dark:bg-red-950/30 border border-red-200 dark:border-red-900/50 p-4 text-center">
                    <p className="text-xs text-red-600 dark:text-red-400 font-medium mb-1">{t('Clock Out')}</p>
                    <p className="text-2xl font-bold text-red-800 dark:text-red-200">{clockOutTime || '--:--'}</p>
                    <p className="text-[11px] text-red-600 dark:text-red-500 mt-1">{clockOutTime ? t('Today') : t('Not clocked out')}</p>
                  </div>
                </div>
                <p className="mt-4 text-center text-xs text-muted-foreground">
                  {verificationMethod === 'face'
                    ? t('Your webcam verifies your face directly in the browser. The face profile is stored on your server and never sent to third parties.')
                    : t('Face or fingerprint verification is provided by Windows Hello, Touch ID, or your device passkey. A standard webcam is not used, and biometric data stays on your device.')}
                </p>
                {verificationMethod === 'face' && !faceNetwork.allowed && (
                  <p className="mt-2 rounded-md bg-amber-50 px-3 py-2 text-center text-xs font-medium text-amber-700 dark:bg-amber-950/40 dark:text-amber-300">
                    {t('Face clock-in is limited to the work-area network. Connect to it and try again.')}
                    {faceNetwork.ip ? ` (${t('Your IP')}: ${faceNetwork.ip})` : ''}
                  </p>
                )}
              </CardContent>
            </Card>

            <FaceVerificationDialog
              open={faceDialog.open}
              mode={faceDialog.mode}
              action={faceDialog.action}
              onClose={() => setFaceDialog((prev) => ({ ...prev, open: false }))}
              onSuccess={handleFaceSuccess}
            />
          </div>
        )}

        {/* Shown to every employee who clocks in, even before the chef posts a menu, so they know where lunch is chosen. */}
        {hasPermission(permissions, 'clock-in-out') && (
            <Card id="todays-lunch" className="scroll-mt-24 overflow-hidden border-emerald-200 shadow-sm dark:border-emerald-900/50">
              <CardContent className="flex flex-col gap-4 p-5 sm:flex-row sm:items-center sm:justify-between">
                <div className="flex items-center gap-3">
                  <div className="rounded-xl bg-emerald-100 p-3 dark:bg-emerald-900/40">
                    <Utensils className="h-5 w-5 text-emerald-700 dark:text-emerald-300" />
                  </div>
                  <div>
                    <p className="font-semibold">{t("Today's lunch")}</p>
                    <p className="text-sm text-muted-foreground">
                      {dashboardData.mealSelection
                        ? dashboardData.mealSelection.selection_type === 'none'
                          ? t("You selected none of today's menus.")
                          : t('Your selection: {{menu}}', { menu: dashboardData.mealSelection.menu_name || t('Selected menu') })
                        : mealMenus.length > 0
                          ? t('Choose a menu or select none.')
                          : t("Today's menu isn't posted yet.")}
                    </p>
                  </div>
                </div>
                {mealMenus.length > 0 && (
                  <Button type="button" variant="outline" onClick={openMealSelection}>
                    {dashboardData.mealSelection ? t('Change selection') : t('View meal menu')}
                  </Button>
                )}
              </CardContent>
            </Card>
          )}

        {/* ── Recent Activities ── */}
        <div className={`grid gap-4 lg:grid-cols-2 ${fadeUp(300)}`}>

          {/* Recent Announcements */}
          {hasPermission(permissions, 'view-announcements') && <Card className="border border-blue-100 dark:border-blue-900/40 shadow-sm dark:bg-card overflow-hidden">
            <CardHeader className="pb-3 pt-5 px-5 border-b">
              <div className="flex items-center justify-between">
                <div>
                  <CardTitle className="text-base font-semibold">{t('Recent Announcements')}</CardTitle>
                  <p className="text-xs text-muted-foreground mt-0.5">{t('Latest company announcements')}</p>
                </div>
                {hasPermission(permissions, 'manage-announcements') && (
                  <Link href={route('hr.announcements.index')} className="flex items-center gap-1 text-xs text-primary font-medium shrink-0 hover:gap-1.5 transition-all duration-150">
                    {t('View all')} <ChevronRight className="h-3.5 w-3.5" />
                  </Link>
                )}
              </div>
            </CardHeader>
            <CardContent className="p-0">
              {recentActivities.announcements.length > 0 ? (
                <div>
                  {recentActivities.announcements.map((announcement: any, i: number) => (
                    <div key={i} className="flex items-start gap-3 px-5 py-3.5 hover:bg-muted/50 dark:hover:bg-muted/60 transition-colors duration-150">
                      <div className="rounded-xl bg-blue-100 dark:bg-blue-900/50 p-2 shrink-0 mt-0.5">
                        <Bell className="h-4 w-4 text-blue-600 dark:text-blue-400" />
                      </div>
                      <div className="flex-1 min-w-0">
                        <div className="flex items-center gap-1.5">
                          <p className="text-sm font-semibold truncate leading-tight">{announcement.title}</p>
                        </div>
                        <p className="text-xs text-muted-foreground mt-0.5">
                          {announcement.category} &bull; {announcement.created_at ? (window.appSettings?.formatDateTimeSimple(announcement.created_at, false) || announcement.created_at) : 'N/A'}
                        </p>
                      </div>
                      {announcement.is_high_priority && (
                        <span className="inline-flex items-center rounded-md px-2 py-1 text-xs font-medium bg-red-50 text-red-700 ring-1 ring-inset ring-red-600/20">{t('Urgent')}</span>
                      )}
                    </div>
                  ))}
                </div>
              ) : (
                <div className="flex flex-col items-center justify-center h-40 gap-3">
                  <div className="rounded-full bg-muted p-4 animate-pulse">
                    <Bell className="h-6 w-6 text-muted-foreground/50" />
                  </div>
                  <p className="text-sm text-muted-foreground">{t('No recent announcements')}</p>
                </div>
              )}
            </CardContent>
          </Card>}

          {/* Upcoming Meetings */}
          {hasPermission(permissions, 'view-meetings') && <Card className="border border-violet-100 dark:border-violet-900/40 shadow-sm dark:bg-card overflow-hidden">
            <CardHeader className="pb-3 pt-5 px-5 border-b">
              <div className="flex items-center justify-between">
                <div>
                  <CardTitle className="text-base font-semibold">{t('Upcoming Meetings')}</CardTitle>
                  <p className="text-xs text-muted-foreground mt-0.5">{t('Scheduled meetings from today onwards')}</p>
                </div>
                {hasPermission(permissions, 'manage-meetings') && (
                  <Link href={route('meetings.meetings.index')} className="flex items-center gap-1 text-xs text-primary font-medium shrink-0 hover:gap-1.5 transition-all duration-150">
                    {t('View all')} <ChevronRight className="h-3.5 w-3.5" />
                  </Link>
                )}
              </div>
            </CardHeader>
            <CardContent className="p-0 max-h-[350px] overflow-auto">
              {recentActivities.meetings.length > 0 ? (
                <div>
                  {recentActivities.meetings.map((meeting: any, i: number) => (
                    <div key={i} className="flex items-center gap-3 px-5 py-3.5 hover:bg-muted/50 dark:hover:bg-muted/60 transition-colors duration-150">
                      <div className="rounded-xl bg-violet-100 dark:bg-violet-900/50 p-2 shrink-0">
                        <Users className="h-4 w-4 text-violet-600 dark:text-violet-400" />
                      </div>
                      <div className="flex-1 min-w-0">
                        <p className="text-sm font-semibold truncate leading-tight">{meeting.title}</p>
                        <p className="text-xs text-muted-foreground mt-0.5">
                          {(() => {
                            if (!meeting.meeting_date) return t('No date set');
                            const dateStr = window.appSettings?.formatDateTimeSimple(meeting.meeting_date, false) || meeting.meeting_date;
                            const timeStr = meeting.start_time && meeting.end_time ? ` • ${meeting.start_time} - ${meeting.end_time}` : '';
                            return dateStr + timeStr;
                          })()}
                        </p>
                      </div>
                      <span className={`inline-flex items-center rounded-md px-2 py-1 text-xs font-medium ring-1 ring-inset ${getStatusColor(meeting.status)}`}>
                        {t(meeting.status)}
                      </span>
                    </div>
                  ))}
                </div>
              ) : (
                <div className="flex flex-col items-center justify-center h-40 gap-3">
                  <div className="rounded-full bg-muted p-4 animate-pulse">
                    <Users className="h-6 w-6 text-muted-foreground/50" />
                  </div>
                  <p className="text-sm text-muted-foreground">{t('No upcoming meetings')}</p>
                </div>
              )}
            </CardContent>
          </Card>}

        </div>

      </div>

      <Dialog open={isMealDialogOpen} onOpenChange={setIsMealDialogOpen}>
        <DialogContent className="max-h-[90vh] max-w-5xl overflow-y-auto">
          <DialogHeader>
            <DialogTitle>{t("Choose today's lunch")}</DialogTitle>
            <DialogDescription>
              {hasClockedInToday
                ? t('Select a menu to see its details, then confirm your choice. You can also choose none.')
                : t('Browse today’s available meals. Clock in before submitting your choice.')}
            </DialogDescription>
          </DialogHeader>

          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {mealMenus.map((menu) => (
              <button
                type="button"
                key={menu.id}
                onClick={() => setSelectedMealMenuId(menu.id)}
                aria-pressed={selectedMealMenuId === menu.id}
                className={`group overflow-hidden rounded-xl border text-left shadow-sm transition-all duration-300 hover:-translate-y-1 hover:shadow-xl ${
                  selectedMealMenuId === menu.id
                    ? 'border-emerald-500 ring-2 ring-emerald-500/30'
                    : 'border-border hover:border-emerald-300'
                }`}
              >
                {menu.image_url ? (
                  <img src={menu.image_url} alt={menu.name} className="h-40 w-full object-cover transition-transform duration-500 group-hover:scale-105" />
                ) : (
                  <div className="flex h-40 items-center justify-center bg-gradient-to-br from-emerald-100 via-amber-50 to-orange-100 dark:from-emerald-950 dark:via-amber-950 dark:to-orange-950">
                    <Utensils className="h-12 w-12 text-emerald-700/70 dark:text-emerald-300/70" />
                  </div>
                )}
                <div className="space-y-1 p-4">
                  <p className="font-semibold">{menu.name}</p>
                  <p className="line-clamp-2 text-sm text-muted-foreground">{menu.description || t('Tap to view menu details.')}</p>
                  <p className="pt-1 text-xs font-medium text-emerald-700 dark:text-emerald-300">
                    {selectedMealMenuId === menu.id ? t('Details selected') : t('View details')}
                  </p>
                </div>
              </button>
            ))}
          </div>

          {selectedMealMenu && (
            <div className="grid gap-4 rounded-xl border bg-muted/30 p-4 sm:grid-cols-[180px_1fr]">
              {selectedMealMenu.image_url ? (
                <img src={selectedMealMenu.image_url} alt={selectedMealMenu.name} className="h-36 w-full rounded-lg object-cover sm:w-[180px]" />
              ) : (
                <div className="flex h-36 items-center justify-center rounded-lg bg-gradient-to-br from-emerald-100 to-orange-100 dark:from-emerald-950 dark:to-orange-950 sm:w-[180px]">
                  <Utensils className="h-10 w-10 text-emerald-700/70 dark:text-emerald-300/70" />
                </div>
              )}
              <div className="flex flex-col justify-center gap-3">
                <div>
                  <h3 className="text-lg font-semibold">{selectedMealMenu.name}</h3>
                  <p className="mt-1 whitespace-pre-wrap text-sm text-muted-foreground">
                    {selectedMealMenu.description || t('No additional details provided.')}
                  </p>
                </div>
                <Button type="button" className="w-fit" disabled={isSubmittingMealChoice || !hasClockedInToday} onClick={() => submitMealChoice('menu')}>
                  {t('Choose this menu')}
                </Button>
              </div>
            </div>
          )}

          {!hasClockedInToday && (
            <p className="text-sm text-muted-foreground">{t('Clock in to submit a meal choice.')}</p>
          )}
          <DialogFooter className="gap-2 sm:justify-between">
            <Button type="button" variant="outline" disabled={isSubmittingMealChoice || !hasClockedInToday} onClick={() => submitMealChoice('none')}>
              {t('None of these menus')}
            </Button>
            <Button type="button" variant="ghost" disabled={isSubmittingMealChoice} onClick={() => setIsMealDialogOpen(false)}>
              {t('Decide later')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </PageTemplate>
  );
}
