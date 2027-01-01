<?php

use App\Models\AttendanceRecord;
use App\Models\Employee;
use App\Models\MealMenu;
use App\Models\MealMenuSchedule;
use App\Models\MealSelection;
use App\Models\Permission;
use App\Models\User;
use Database\Seeders\LocalChefDemoSeeder;
use Database\Seeders\MealAccessControlSeeder;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;
use Illuminate\Support\Facades\Hash;
use Illuminate\Http\UploadedFile;
use Illuminate\Support\Facades\Storage;
use Inertia\Testing\AssertableInertia as Assert;
use Spatie\Permission\Models\Role;

function createMealOrderingUsers(): array
{
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');
    $employeeRole = Role::firstOrCreate(
        ['name' => 'employee', 'guard_name' => 'web', 'created_by' => $company->id],
        ['label' => 'Employee', 'description' => 'Employee role', 'created_by' => $company->id]
    );
    $employeeRole->givePermissionTo(Permission::where('name', 'clock-in-out')->firstOrFail());

    $employee = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    $employee->assignRole($employeeRole);
    Employee::create([
        'user_id' => $employee->id,
        'employee_id' => 'MEAL-EMP-'.$employee->id,
        'employee_status' => 'active',
        'created_by' => $company->id,
    ]);

    app(MealAccessControlSeeder::class)->run();
    $chefRole = Role::where('name', 'chef')->where('created_by', $company->id)->firstOrFail();
    $chef = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    $chef->assignRole($employeeRole);
    $chef->assignRole($chefRole);
    Employee::create([
        'user_id' => $chef->id,
        'employee_id' => 'MEAL-CHEF-'.$chef->id,
        'employee_status' => 'active',
        'created_by' => $company->id,
    ]);

    return [$company, $employee, $chef, $employeeRole, $chefRole];
}

test('chef role is added without removing employee access and can manage reusable menus', function () {
    [$company, $employee, $chef, $employeeRole, $chefRole] = createMealOrderingUsers();
    Storage::fake('public');

    expect($chef->type)->toBe('employee')
        ->and($chef->hasRole($employeeRole))->toBeTrue()
        ->and($chef->hasRole($chefRole))->toBeTrue()
        ->and($chef->can('clock-in-out'))->toBeTrue();

    $this->actingAs($chef)
        ->post(route('hr.meal-menus.store'), [
            'name' => 'Jollof Rice',
            'description' => 'Rice served with vegetables and chicken.',
            'image' => UploadedFile::fake()->image('jollof.jpg'),
            'is_active' => true,
        ])
        ->assertRedirect()
        ->assertSessionHas('success');

    $menu = MealMenu::where('name', 'Jollof Rice')->firstOrFail();
    expect($menu->is_active)->toBeTrue()
        ->and($menu->created_by)->toBe($chef->id)
        ->and(Storage::disk('public')->exists($menu->image_path))->toBeTrue();

    $this->actingAs($company)
        ->put(route('hr.employees.chef-role.update', $employee->employee), ['is_chef' => true])
        ->assertRedirect()
        ->assertSessionHas('success');

    $employee->refresh();
    expect($employee->type)->toBe('employee')
        ->and($employee->hasRole($employeeRole))->toBeTrue()
        ->and($employee->hasRole($chefRole))->toBeTrue()
        ->and($employee->can('clock-in-out'))->toBeTrue();
});

test('clocked-in employees can choose a reusable menu or none and chefs see the daily submissions', function () {
    [$company, $employee, $chef] = createMealOrderingUsers();
    $menu = MealMenu::create([
        'name' => 'Waakye',
        'description' => 'Beans and rice with stew.',
        'is_active' => true,
        'created_by' => $company->id,
        'created_by_user_id' => $chef->id,
    ]);
    AttendanceRecord::create([
        'employee_id' => $employee->id,
        'date' => today()->toDateString(),
        'clock_in' => '08:00:00',
        'status' => 'present',
        'created_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->get(route('hr.my-attendance'))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->where('dashboardData.mealSelectionRequired', true)
            ->where('dashboardData.mealMenus.0.name', 'Waakye'));

    $this->post(route('hr.meal-selections.store'), [
        'selection_type' => 'menu',
        'meal_menu_id' => $menu->id,
    ])->assertRedirect()->assertSessionHas('success');

    $this->post(route('hr.meal-selections.store'), [
        'selection_type' => 'none',
    ])->assertRedirect()->assertSessionHas('success');

    $otherCompany = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $otherEmployee = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $otherCompany->id,
    ]);
    Employee::create([
        'user_id' => $otherEmployee->id,
        'employee_id' => 'MEAL-FOREIGN-'.$otherEmployee->id,
        'employee_status' => 'active',
        'created_by' => $otherCompany->id,
    ]);
    $otherMenu = MealMenu::create([
        'name' => 'Foreign menu',
        'is_active' => true,
        'created_by' => $otherCompany->id,
    ]);
    MealSelection::create([
        'employee_id' => $otherEmployee->id,
        'meal_menu_id' => $otherMenu->id,
        'created_by' => $otherCompany->id,
        'service_date' => today()->toDateString(),
        'selection_type' => 'menu',
        'selected_at' => now(),
    ]);

    expect(MealSelection::where('employee_id', $employee->id)->count())->toBe(1)
        ->and(MealSelection::where('employee_id', $employee->id)->first()->selection_type)->toBe('none')
        ->and(MealSelection::where('employee_id', $employee->id)->first()->meal_menu_id)->toBeNull();

    $this->actingAs($chef)
        ->get(route('hr.chef.meal-submissions.index'))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->component('hr/meal-menus/submissions')
            ->where('noneCount', 1)
            ->has('submissions.data', 1)
            ->where('submissions.data.0.employee_name', $employee->name)
            ->where('submissions.data.0.selection_type', 'none'));

    $this->actingAs($employee)
        ->get(route('hr.chef.meal-submissions.index'))
        ->assertForbidden();
});

test('regular employees can view the active meal menu before clocking in', function () {
    [$company, $employee] = createMealOrderingUsers();
    $menu = MealMenu::create([
        'name' => 'Banku and tilapia',
        'description' => 'Grilled tilapia with banku.',
        'is_active' => true,
        'created_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->get(route('hr.my-attendance'))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->where('dashboardData.mealSelectionRequired', false)
            ->where('dashboardData.mealMenus.0.name', $menu->name)
            ->where('dashboardData.todayAttendance', null));

    $this->actingAs($employee)
        ->post(route('hr.meal-selections.store'), [
            'selection_type' => 'menu',
            'meal_menu_id' => $menu->id,
        ])
        ->assertSessionHasErrors('meal_selection');
});

test('employees cannot submit a meal choice before clocking in or select another company menu', function () {
    [$company, $employee, $chef] = createMealOrderingUsers();
    $otherCompany = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $foreignMenu = MealMenu::create([
        'name' => 'Foreign menu',
        'is_active' => true,
        'created_by' => $otherCompany->id,
    ]);

    $this->actingAs($employee)->post(route('hr.meal-selections.store'), [
        'selection_type' => 'none',
    ])->assertSessionHasErrors('meal_selection');

    AttendanceRecord::create([
        'employee_id' => $employee->id,
        'date' => today()->toDateString(),
        'clock_in' => '08:00:00',
        'status' => 'present',
        'created_by' => $company->id,
    ]);

    $this->post(route('hr.meal-selections.store'), [
        'selection_type' => 'menu',
        'meal_menu_id' => $foreignMenu->id,
    ])->assertNotFound();

    expect(MealSelection::count())->toBe(0);
});

test('chef can schedule daily menus for multiple dates with default fallback to all active menus', function () {
    [$company, $employee, $chef] = createMealOrderingUsers();
    $jollof = MealMenu::create([
        'name' => 'Jollof Rice',
        'description' => 'Rice served with vegetables and chicken.',
        'is_active' => true,
        'created_by' => $company->id,
        'created_by_user_id' => $chef->id,
    ]);
    $waakye = MealMenu::create([
        'name' => 'Waakye',
        'description' => 'Beans and rice with stew.',
        'is_active' => true,
        'created_by' => $company->id,
        'created_by_user_id' => $chef->id,
    ]);
    MealMenu::create([
        'name' => 'Banku and tilapia',
        'description' => 'Paused menu.',
        'is_active' => false,
        'created_by' => $company->id,
        'created_by_user_id' => $chef->id,
    ]);
    AttendanceRecord::create([
        'employee_id' => $employee->id,
        'date' => today()->toDateString(),
        'clock_in' => '08:00:00',
        'status' => 'present',
        'created_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->get(route('hr.my-attendance'))
        ->assertInertia(fn (Assert $page) => $page
            ->where('dashboardData.mealSelectionRequired', true)
            ->has('dashboardData.mealMenus', 2)
            ->where('dashboardData.mealMenus.0.name', 'Jollof Rice')
            ->where('dashboardData.mealMenus.1.name', 'Waakye'));

    $this->actingAs($chef)
        ->post(route('hr.meal-menus.schedule'), [
            'date' => today()->toDateString(),
            'scope' => 'day',
            'meal_menu_ids' => [$waakye->id],
        ])
        ->assertRedirect()
        ->assertSessionHas('success');

    expect(MealMenuSchedule::whereDate('schedule_date', today()->toDateString())
        ->pluck('meal_menu_id')
        ->all())->toBe([$waakye->id]);

    $this->actingAs($employee)
        ->get(route('hr.my-attendance'))
        ->assertInertia(fn (Assert $page) => $page
            ->has('dashboardData.mealMenus', 1)
            ->where('dashboardData.mealMenus.0.name', 'Waakye'));

    $this->actingAs($employee)
        ->post(route('hr.meal-selections.store'), [
            'selection_type' => 'menu',
            'meal_menu_id' => $jollof->id,
        ])
        ->assertNotFound();

    $this->actingAs($employee)
        ->post(route('hr.meal-selections.store'), [
            'selection_type' => 'menu',
            'meal_menu_id' => $waakye->id,
        ])
        ->assertRedirect()
        ->assertSessionHas('success');

    $this->actingAs($chef)
        ->post(route('hr.meal-menus.schedule'), [
            'date' => today()->toDateString(),
            'scope' => 'day',
            'meal_menu_ids' => [],
        ])
        ->assertRedirect()
        ->assertSessionHas('success');

    $this->actingAs($employee)
        ->get(route('hr.my-attendance'))
        ->assertInertia(fn (Assert $page) => $page->has('dashboardData.mealMenus', 2));

    $this->actingAs($chef)
        ->post(route('hr.meal-menus.schedule'), [
            'start_date' => today()->toDateString(),
            'end_date' => today()->addDays(2)->toDateString(),
            'meal_menu_ids' => [$waakye->id],
        ])
        ->assertRedirect()
        ->assertSessionHas('success');

    expect(MealMenuSchedule::orderBy('schedule_date')
        ->pluck('meal_menu_id', 'schedule_date')
        ->map(fn ($id) => (int) $id)
        ->values()
        ->all())->toBe([$waakye->id, $waakye->id, $waakye->id]);

    $this->actingAs($employee)
        ->get(route('hr.my-attendance'))
        ->assertInertia(fn (Assert $page) => $page
            ->has('dashboardData.mealMenus', 1)
            ->where('dashboardData.mealMenus.0.name', 'Waakye'));

    $this->actingAs($chef)
        ->post(route('hr.meal-menus.schedule'), [
            'date' => today()->toDateString(),
            'meal_menu_ids' => [$jollof->id],
        ])
        ->assertRedirect()
        ->assertSessionHas('success');

    $this->actingAs($employee)
        ->get(route('hr.my-attendance'))
        ->assertInertia(fn (Assert $page) => $page
            ->has('dashboardData.mealMenus', 1)
            ->where('dashboardData.mealMenus.0.name', 'Jollof Rice'));

    $this->actingAs($employee)
        ->get(route('hr.my-meal-submissions.index'))
        ->assertInertia(fn (Assert $page) => $page
            ->has('scheduledMenus', 3)
            ->where('scheduledMenus.0.date', today()->toDateString())
            ->where('scheduledMenus.0.menus.0', 'Jollof Rice')
            ->where('scheduledMenus.1.menus.0', 'Waakye'));

    $this->actingAs($chef)
        ->get(route('hr.meal-menus.index', ['schedule_date' => today()->toDateString()]))
        ->assertInertia(fn (Assert $page) => $page
            ->component('hr/meal-menus/index')
            ->where('scheduleDate', today()->toDateString())
            ->where('dayMenuIds', [$jollof->id])
            ->has('schedules', 3)
            ->where('schedules.0.date', today()->toDateString()));

    $this->actingAs($chef)
        ->delete(route('hr.meal-menus.schedule.destroy'), ['date' => today()->toDateString()])
        ->assertRedirect()
        ->assertSessionHas('success');

    expect(MealMenuSchedule::whereDate('schedule_date', today()->toDateString())->count())->toBe(0);
});

test('meal schedule requires permission and only accepts active company menus', function () {
    [$company, $employee, $chef] = createMealOrderingUsers();
    $inactiveMenu = MealMenu::create([
        'name' => 'Paused Menu',
        'is_active' => false,
        'created_by' => $company->id,
    ]);
    $otherCompany = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $foreignMenu = MealMenu::create([
        'name' => 'Foreign menu',
        'is_active' => true,
        'created_by' => $otherCompany->id,
    ]);

    $this->actingAs($employee)
        ->post(route('hr.meal-menus.schedule'), [
            'date' => today()->toDateString(),
            'scope' => 'day',
            'meal_menu_ids' => [$inactiveMenu->id],
        ])
        ->assertForbidden();

    $this->actingAs($chef)
        ->post(route('hr.meal-menus.schedule'), [
            'date' => today()->toDateString(),
            'scope' => 'day',
            'meal_menu_ids' => [$inactiveMenu->id],
        ])
        ->assertSessionHasErrors('meal_menu_ids');

    $this->actingAs($chef)
        ->post(route('hr.meal-menus.schedule'), [
            'date' => today()->toDateString(),
            'scope' => 'week',
            'meal_menu_ids' => [$foreignMenu->id],
        ])
        ->assertSessionHasErrors('meal_menu_ids');

    expect(MealMenuSchedule::count())->toBe(0);
});

test('local chef demo seeder provisions a login with employee and chef access', function () {
    [$company] = createMealOrderingUsers();
    putenv('MEAL_CHEF_PASSWORD=local-test-password');

    try {
        app(LocalChefDemoSeeder::class)->run();
    } finally {
        putenv('MEAL_CHEF_PASSWORD');
    }

    $user = User::where('email', 'cementchef@gcg.local')->firstOrFail();
    $chefRole = Role::where('name', 'chef')->where('created_by', $company->id)->firstOrFail();
    $employeeRole = Role::where('name', 'employee')->where('created_by', $company->id)->firstOrFail();

    expect($user->name)->toBe('cementchef')
        ->and($user->type)->toBe('employee')
        ->and($user->hasRole($employeeRole))->toBeTrue()
        ->and($user->hasRole($chefRole))->toBeTrue()
        ->and($user->can('clock-in-out'))->toBeTrue()
        ->and(Hash::check('local-test-password', $user->password))->toBeTrue()
        ->and(Employee::where('user_id', $user->id)->where('created_by', $company->id)->exists())->toBeTrue();
});
