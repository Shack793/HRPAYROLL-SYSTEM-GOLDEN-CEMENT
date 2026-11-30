import { BrandLockup } from '@/components/brand';

export default function AppLogo({ position }: { position?: 'left' | 'right' }) {
    return (
        <div className={`flex w-full items-center ${position === 'right' ? 'flex-row-reverse' : 'flex-row'}`}>
            <BrandLockup product="HR & Payroll" markClassName="w-14" />
        </div>
    );
}
