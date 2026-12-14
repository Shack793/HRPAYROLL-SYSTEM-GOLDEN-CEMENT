<?php

namespace App\Services;

use Illuminate\Support\Facades\Http;
use RuntimeException;

class KeycloakRoleAdmin
{
    public const CATALOG = [
        'finance_officer' => [
            'module' => 'Finance & Billing',
            'label' => 'Finance officer',
            'description' => 'Bills deliveries, records receipts and supplier bills, and prepares journals.',
        ],
        'cashier' => [
            'module' => 'Finance & Billing',
            'label' => 'Cashier',
            'description' => 'Records distributor payments and allocates them to invoices.',
        ],
        'credit_controller' => [
            'module' => 'Finance & Billing',
            'label' => 'Credit controller',
            'description' => 'Runs the credit desk and collections, and decides smaller credit requests.',
        ],
        'finance_supervisor' => [
            'module' => 'Finance & Billing',
            'label' => 'Finance supervisor',
            'description' => 'Approves credit notes, refunds and journals, and closes the month.',
        ],
        'finance_manager' => [
            'module' => 'Finance & Billing',
            'label' => 'Finance manager',
            'description' => 'Approves the largest changes, budgets and approval rules.',
        ],
        'auditor' => [
            'module' => 'Finance & Billing',
            'label' => 'Auditor',
            'description' => 'Reads reports and the audit trail, and changes nothing.',
        ],
        'executive' => [
            'module' => 'Finance & Billing',
            'label' => 'Executive',
            'description' => 'Follows the command centre and reports.',
        ],
        'system_admin' => [
            'module' => 'Finance & Billing',
            'label' => 'System administrator',
            'description' => 'Manages finance staff, settings and approval rules; cannot post money.',
        ],
        'sales_manager' => [
            'module' => 'Sales',
            'label' => 'Sales manager',
            'description' => 'Approves distributor orders and manages the sales team and targets.',
        ],
        'sales_officer' => [
            'module' => 'Sales',
            'label' => 'Sales officer',
            'description' => 'Looks after assigned distributors and takes orders for them.',
        ],
        'appointment_officer' => [
            'module' => 'Plant Operations',
            'label' => 'Appointment officer',
            'description' => 'Runs the company fleet, routes, driver approvals and fuel.',
        ],
        'weighbridge_operator' => [
            'module' => 'Plant Operations',
            'label' => 'Weighbridge operator',
            'description' => 'Weighs trucks in and out; typed weights wait for a supervisor.',
        ],
        'weighbridge_supervisor' => [
            'module' => 'Plant Operations',
            'label' => 'Weighbridge supervisor',
            'description' => 'Reviews weighing exceptions and approves receipt adjustments.',
        ],
        'gate_officer' => [
            'module' => 'Plant Operations',
            'label' => 'Gate officer',
            'description' => 'Lets trucks in and out after checking their documents.',
        ],
        'raw_material_officer' => [
            'module' => 'Plant Operations',
            'label' => 'Raw material officer',
            'description' => 'Receives raw materials, issues them to production and records returns.',
        ],
        'warehouse_officer' => [
            'module' => 'Plant Operations',
            'label' => 'Warehouse officer',
            'description' => 'Confirms raw-material offloads into the warehouse.',
        ],
        'finished_goods_officer' => [
            'module' => 'Plant Operations',
            'label' => 'Finished goods officer',
            'description' => 'Plans production and keeps the finished goods.',
        ],
        'operations_supervisor' => [
            'module' => 'Plant Operations',
            'label' => 'Operations supervisor',
            'description' => 'Approves plant exceptions, counts and bills of quantities.',
        ],
        'operations_viewer' => [
            'module' => 'Plant Operations',
            'label' => 'Operations viewer',
            'description' => 'Sees plant operations and changes nothing.',
        ],
        'driver' => [
            'module' => 'Plant Operations',
            'label' => 'Driver',
            'description' => 'Sees their own trips, route, location and fuel requests.',
        ],
    ];

    private ?string $accessToken = null;

    private ?int $accessTokenExpiresAt = null;

    /**
     * @return list<array{name: string, module: string, label: string, description: string}>
     */
    public function catalog(): array
    {
        $roles = [];

        foreach (self::CATALOG as $name => $role) {
            $roles[] = [
                'name' => $name,
                'module' => $role['module'],
                'label' => $role['label'],
                'description' => $role['description'],
            ];
        }

        return $roles;
    }

    /**
     * Everyone who can sign in to the shared apps, excluding Keycloak's own service accounts.
     *
     * @return list<array{subject: string, username: string, name: string, email: string, enabled: bool}>
     */
    public function users(): array
    {
        $users = $this->request('get', '/users', [], [
            'briefRepresentation' => 'true',
            'first' => 0,
            'max' => 2000,
        ]);

        return collect($users)
            ->filter(fn ($user) => is_array($user) && isset($user['id']) && (string) $user['id'] !== '')
            ->reject(fn ($user) => str_starts_with((string) ($user['username'] ?? ''), 'service-account-'))
            ->map(function (array $user): array {
                $username = (string) ($user['username'] ?? '');
                $name = trim(((string) ($user['firstName'] ?? '')).' '.((string) ($user['lastName'] ?? '')));

                return [
                    'subject' => (string) $user['id'],
                    'username' => $username,
                    'name' => $name !== '' ? $name : $username,
                    'email' => (string) ($user['email'] ?? ''),
                    'enabled' => (bool) ($user['enabled'] ?? false),
                ];
            })
            ->sortBy('name', SORT_NATURAL | SORT_FLAG_CASE)
            ->values()
            ->all();
    }

    /**
     * @return list<string>
     */
    public function rolesFor(string $subject): array
    {
        $roles = $this->request('get', '/users/'.rawurlencode($subject).'/role-mappings/realm');

        return collect($roles)
            ->pluck('name')
            ->intersect(array_keys(self::CATALOG))
            ->values()
            ->all();
    }

    /**
     * @param  list<string>  $roles
     * @return list<string>
     */
    public function sync(string $subject, array $roles): array
    {
        $roles = array_values(array_unique(array_intersect($roles, array_keys(self::CATALOG))));
        $current = $this->rolesFor($subject);

        $add = array_values(array_diff($roles, $current));
        $remove = array_values(array_diff($current, $roles));

        if ($add !== []) {
            $this->request('post', '/users/'.rawurlencode($subject).'/role-mappings/realm', $this->representations($add));
        }

        if ($remove !== []) {
            $this->request('delete', '/users/'.rawurlencode($subject).'/role-mappings/realm', $this->representations($remove));
        }

        return $roles;
    }

    public function findUserIdByEmail(string $email): ?string
    {
        $users = $this->request('get', '/users', [], [
            'email' => $email,
            'exact' => 'true',
            'briefRepresentation' => 'true',
            'max' => '2',
        ]);

        if (count($users) !== 1) {
            return null;
        }

        $id = $users[0]['id'] ?? null;

        return is_string($id) && $id !== '' ? $id : null;
    }

    public function signOut(string $subject): void
    {
        $this->request('post', '/users/'.rawurlencode($subject).'/logout');
    }

    /**
     * @return array<string, mixed>
     */
    private function request(string $method, string $path, array $data = [], array $query = []): array
    {
        $url = $this->url('/admin/realms/'.rawurlencode($this->realm()).$path);
        $pending = Http::withToken($this->token())->acceptJson()->timeout(20);

        $response = match ($method) {
            'get' => $pending->get($url, $query),
            'delete' => $pending->delete($url, $data),
            default => $pending->{$method}($url, $data),
        };

        if ($response->failed()) {
            $message = $response->json('errorMessage') ?? $response->json('error_description') ?? $response->body();

            throw new RuntimeException('Keycloak refused the request: '.trim((string) $message));
        }

        if ($response->noContent() || trim($response->body()) === '') {
            return [];
        }

        $json = $response->json();

        return is_array($json) ? $json : [];
    }

    /**
     * @param  list<string>  $names
     * @return list<array{id: string, name: string}>
     */
    private function representations(array $names): array
    {
        $roles = collect($this->request('get', '/roles', [], ['briefRepresentation' => 'true', 'max' => '2000']))
            ->keyBy('name');

        $representations = [];

        foreach ($names as $name) {
            $role = $roles->get($name);

            if (! is_array($role) || ! isset($role['id'])) {
                throw new RuntimeException("The Keycloak realm does not have the {$name} role.");
            }

            $representations[] = ['id' => $role['id'], 'name' => $name];
        }

        return $representations;
    }

    private function token(): string
    {
        if ($this->accessToken !== null && $this->accessTokenExpiresAt !== null && now()->timestamp < $this->accessTokenExpiresAt) {
            return $this->accessToken;
        }

        $clientId = (string) config('services.keycloak.admin_client_id');
        $clientSecret = (string) config('services.keycloak.admin_client_secret');

        if ($clientId === '' || $clientSecret === '') {
            throw new RuntimeException('Keycloak role administration is not configured.');
        }

        $response = Http::asForm()->acceptJson()->timeout(20)->post(
            $this->url('/realms/'.rawurlencode($this->realm()).'/protocol/openid-connect/token'),
            [
                'grant_type' => 'client_credentials',
                'client_id' => $clientId,
                'client_secret' => $clientSecret,
            ],
        );

        $token = $response->json('access_token');

        if ($response->failed() || ! is_string($token) || $token === '') {
            throw new RuntimeException('Keycloak role administration could not sign in.');
        }

        $this->accessToken = $token;
        $this->accessTokenExpiresAt = now()->addSeconds(max(30, (int) $response->json('expires_in', 60) - 30))->timestamp;

        return $this->accessToken;
    }

    private function url(string $path): string
    {
        $base = rtrim((string) config('services.keycloak.admin_url'), '/');

        if ($base === '') {
            throw new RuntimeException('Keycloak role administration is not configured.');
        }

        return $base.$path;
    }

    private function realm(): string
    {
        return (string) config('services.keycloak.realms', 'pms');
    }
}
