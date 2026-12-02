import { Head } from '@inertiajs/react';
import { ArrowRight, Factory, Truck, Users } from 'lucide-react';

interface ModuleChooserProps {
    hrAuthenticated: boolean;
    hrUserName?: string | null;
    financeUrl: string;
    plantUrl: string;
    available: string[];
    rolesKnown: boolean;
}

const CARD =
    'group rounded-2xl border border-white/15 bg-slate-950/65 p-7 shadow-xl shadow-black/20 backdrop-blur-md transition hover:border-amber-400/70 hover:bg-slate-950/75';
const CTA = 'mt-7 inline-flex items-center gap-2 font-medium text-amber-300';

export default function ModuleChooser({
    hrAuthenticated,
    hrUserName,
    financeUrl,
    plantUrl,
    available,
    rolesKnown,
}: ModuleChooserProps) {
    const sceneUrl = `${financeUrl.replace(/\/+$/, '')}/operations/index.html?background=1`;
    const restrict = rolesKnown;
    const can = (key: string) => !restrict || available.includes(key);
    const showHr = can('hr');
    const showFinance = can('finance');
    const showPlant = can('plant');
    const columns = [showHr, showFinance, showPlant].filter(Boolean).length;

    return (
        <>
            <Head title="Golden Cement | Choose a module" />
            <main className="relative isolate flex min-h-screen items-center overflow-hidden bg-slate-950 px-6 py-16 text-white">
                <iframe
                    src={sceneUrl}
                    title="Animated Golden Cement factory and delivery trucks"
                    aria-hidden="true"
                    tabIndex={-1}
                    sandbox="allow-scripts"
                    className="pointer-events-none fixed inset-0 h-screen w-full border-0"
                />
                <div aria-hidden="true" className="absolute inset-0 bg-gradient-to-r from-slate-950 via-slate-950/85 to-slate-950/45" />
                <div aria-hidden="true" className="absolute inset-0 bg-gradient-to-b from-slate-950/35 via-transparent to-slate-950/75" />

                <div className="relative z-10 mx-auto w-full max-w-5xl">
                    <p className="text-sm font-semibold tracking-[0.3em] text-amber-400 uppercase">Golden Cement</p>
                    <h1 className="mt-4 text-4xl font-bold tracking-tight drop-shadow-[0_6px_24px_rgba(0,0,0,0.8)] sm:text-5xl">
                        Choose your workspace
                    </h1>
                    <p className="mt-4 max-w-2xl text-slate-200">
                        One sign-in for Golden Cement’s people operations, finance and plant teams.
                    </p>

                    {!hrAuthenticated ? (
                        <a
                            href="/hr/portal/login"
                            className="mt-6 inline-flex items-center gap-2 rounded-lg bg-amber-400 px-4 py-2.5 text-sm font-semibold text-slate-950 transition hover:bg-amber-300"
                        >
                            Sign in once <ArrowRight className="h-4 w-4" />
                        </a>
                    ) : null}

                    {columns === 0 ? (
                        <p className="mt-10 rounded-2xl border border-white/15 bg-slate-950/65 p-7 text-slate-200 shadow-xl shadow-black/20 backdrop-blur-md">
                            This account has no workspace yet. Ask an administrator to add your HR, Finance or Plant role.
                        </p>
                    ) : (
                        <div className={`mt-10 grid gap-5 ${columns === 3 ? 'md:grid-cols-3' : columns === 2 ? 'md:grid-cols-2' : 'md:grid-cols-1'}`}>
                            {showHr ? (
                                <a
                                    href={hrAuthenticated ? '/hr/dashboard' : '/hr/login'}
                                    className={CARD}
                                >
                                    <Users className="h-8 w-8 text-amber-400" />
                                    <h2 className="mt-6 text-2xl font-semibold">HR &amp; Payroll</h2>
                                    <p className="mt-2 text-sm text-slate-200">
                                        {hrAuthenticated
                                            ? `Continue as ${hrUserName ?? 'your HR account'}.`
                                            : 'Sign in with your linked Golden Cement account.'}
                                    </p>
                                    <span className={CTA}>
                                        {hrAuthenticated ? 'Open HR' : 'Sign in'} <ArrowRight className="h-4 w-4 transition group-hover:translate-x-1" />
                                    </span>
                                </a>
                            ) : null}

                            {showFinance ? (
                                <a href={financeUrl} className={CARD}>
                                    <Factory className="h-8 w-8 text-amber-400" />
                                    <h2 className="mt-6 text-2xl font-semibold">Finance &amp; Billing</h2>
                                    <p className="mt-2 text-sm text-slate-200">
                                        Invoices, receipts, credit and the distributor portal. Access is checked against your Finance roles.
                                    </p>
                                    <span className={CTA}>
                                        Open Finance <ArrowRight className="h-4 w-4 transition group-hover:translate-x-1" />
                                    </span>
                                </a>
                            ) : null}

                            {showPlant ? (
                                <a href={plantUrl} className={CARD}>
                                    <Truck className="h-8 w-8 text-amber-400" />
                                    <h2 className="mt-6 text-2xl font-semibold">Plant Operations</h2>
                                    <p className="mt-2 text-sm text-slate-200">
                                        Appointments, weighbridge, raw materials and finished goods. Access is checked against your Plant roles.
                                    </p>
                                    <span className={CTA}>
                                        Open Plant <ArrowRight className="h-4 w-4 transition group-hover:translate-x-1" />
                                    </span>
                                </a>
                            ) : null}
                        </div>
                    )}

                    <p className="mt-10 text-xs text-slate-300">Only your authorized roles grant access inside each workspace.</p>
                </div>
            </main>
        </>
    );
}
