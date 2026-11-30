import { BrandLockup } from '@/components/brand';
import { Head, Link, router } from '@inertiajs/react';
import { ArrowRight, Factory, Landmark, Users, type LucideIcon } from 'lucide-react';

interface Module {
    key: string;
    label: string;
    url: string;
    roles: string[];
}

interface ModuleChooserProps {
    hrAuthenticated: boolean;
    hrUserName?: string | null;
    signInUrl: string;
    modules: Module[];
}

const DETAILS: Record<string, { icon: LucideIcon; description: string }> = {
    hr: { icon: Users, description: 'Employees, attendance, leave and payroll.' },
    finance: { icon: Landmark, description: 'Invoices, receipts, credit and distributor accounts.' },
    plant: { icon: Factory, description: 'Appointments, weighbridge, raw materials and finished goods.' },
};

const CARD =
    'group flex flex-col rounded-2xl border border-border bg-card p-6 shadow-[var(--shadow-card)] transition duration-200 hover:-translate-y-0.5 hover:shadow-[var(--shadow-pop)] focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none';

export default function ModuleChooser({ hrAuthenticated, hrUserName, signInUrl, modules }: ModuleChooserProps) {
    const firstName = hrUserName?.trim().split(/\s+/)[0] ?? '';

    return (
        <>
            <Head title="Choose a workspace" />
            <div className="flex min-h-screen flex-col bg-background text-foreground">
                <header className="border-b border-border bg-card">
                    <div className="mx-auto flex h-16 w-full max-w-6xl items-center justify-between gap-4 px-4 sm:px-6">
                        <Link href="/" aria-label="Golden Cement">
                            <BrandLockup product="Workspaces" markClassName="w-14" />
                        </Link>
                        <div className="flex items-center gap-3">
                            {hrAuthenticated ? (
                                <>
                                    {hrUserName ? <span className="hidden text-sm font-medium text-ink sm:inline">{hrUserName}</span> : null}
                                    <button
                                        type="button"
                                        onClick={() => router.post(route('logout'))}
                                        className="rounded-lg border border-border bg-card px-3 py-1.5 text-sm font-medium text-foreground transition hover:bg-accent hover:text-accent-foreground"
                                    >
                                        Sign out
                                    </button>
                                </>
                            ) : (
                                <a
                                    href={signInUrl}
                                    className="rounded-lg bg-primary px-3 py-1.5 text-sm font-medium text-primary-foreground transition hover:opacity-90"
                                >
                                    Sign in
                                </a>
                            )}
                        </div>
                    </div>
                </header>

                <main className="mx-auto w-full max-w-6xl flex-1 px-4 py-12 sm:px-6 sm:py-16">
                    <div className="text-center">
                        <h1 className="text-3xl font-bold tracking-tight text-ink sm:text-4xl">
                            {firstName ? `Welcome back, ${firstName}` : 'Welcome back'}
                        </h1>
                        <p className="mt-2 text-muted-foreground">Choose where you want to work.</p>
                    </div>

                    {modules.length === 0 ? (
                        <p className="mx-auto mt-10 max-w-xl rounded-2xl border border-border bg-card p-6 text-center text-sm text-muted-foreground shadow-[var(--shadow-card)]">
                            {hrAuthenticated
                                ? 'This account has no workspace yet. Ask an administrator to add your HR, Finance or Plant role.'
                                : 'Sign in to see the workspaces you can open.'}
                        </p>
                    ) : (
                        <div className="mx-auto mt-10 grid max-w-5xl gap-5 sm:grid-cols-2 lg:grid-cols-3">
                            {modules.map((module) => {
                                const detail = DETAILS[module.key];
                                const Icon = detail?.icon ?? Users;

                                return (
                                    <a key={module.key} href={module.url} className={CARD}>
                                        <span className="flex size-11 items-center justify-center rounded-xl bg-accent text-accent-foreground">
                                            <Icon className="size-5" aria-hidden="true" />
                                        </span>
                                        <h2 className="mt-5 text-lg font-semibold text-ink">{module.label}</h2>
                                        <p className="mt-1 text-sm text-muted-foreground">{detail?.description}</p>
                                        {module.roles.length > 0 ? (
                                            <span className="mt-4 flex flex-wrap gap-1.5">
                                                {module.roles.map((role) => (
                                                    <span key={role} className="rounded-full bg-accent px-2.5 py-0.5 text-xs font-medium text-accent-foreground">
                                                        {role}
                                                    </span>
                                                ))}
                                            </span>
                                        ) : null}
                                        <span className="mt-auto flex items-center gap-1.5 pt-6 text-sm font-medium text-primary">
                                            Open <ArrowRight className="size-4 transition group-hover:translate-x-0.5 rtl:rotate-180 rtl:group-hover:-translate-x-0.5" aria-hidden="true" />
                                        </span>
                                    </a>
                                );
                            })}
                        </div>
                    )}
                </main>

                <footer className="py-6 text-center text-xs text-muted-foreground">Golden Cement Ghana Ltd.</footer>
            </div>
        </>
    );
}
