<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Factories\HasFactory;

class HrType extends BaseModel
{
    use HasFactory;

    public const CATEGORIES = [
        'assessment' => 'Assessment',
        'warning' => 'Warning',
        'termination' => 'Termination',
        'complaint' => 'Complaint',
    ];

    protected $fillable = [
        'category',
        'name',
        'description',
        'status',
        'created_by',
    ];

    protected $casts = [
        'created_by' => 'integer',
    ];

    public function scopeCategory($query, string $category)
    {
        return $query->where('category', $category);
    }

    public function scopeActive($query)
    {
        return $query->where('status', 'active');
    }

    public function creator()
    {
        return $this->belongsTo(User::class, 'created_by');
    }

    public function candidateAssessments()
    {
        return $this->hasMany(CandidateAssessment::class, 'assessment_type_id');
    }

    public function warnings()
    {
        return $this->hasMany(Warning::class, 'warning_type_id');
    }

    public function terminations()
    {
        return $this->hasMany(Termination::class, 'termination_type_id');
    }

    public function complaints()
    {
        return $this->hasMany(Complaint::class, 'complaint_type_id');
    }

    public static function categoryLabel(string $category): string
    {
        return self::CATEGORIES[$category] ?? ucfirst($category);
    }
}
