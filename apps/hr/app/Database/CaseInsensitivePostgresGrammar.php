<?php

namespace App\Database;

use Illuminate\Database\Query\Builder;
use Illuminate\Database\Query\Grammars\PostgresGrammar;

/**
 * MySQL's LIKE ignores case while PostgreSQL's does not. This grammar compiles
 * `like` / `not like` as `ilike` / `not ilike` so searches behave the same way.
 * Explicitly case-sensitive whereLike() calls are left untouched.
 */
class CaseInsensitivePostgresGrammar extends PostgresGrammar
{
    protected function whereBasic(Builder $query, $where)
    {
        $operator = strtolower(trim(preg_replace('/\s+/', ' ', $where['operator'])));

        if ($operator === 'like' || $operator === 'not like') {
            $where['operator'] = $operator === 'like' ? 'ilike' : 'not ilike';
        }

        return parent::whereBasic($query, $where);
    }

    protected function whereLike(Builder $query, $where)
    {
        if ($where['caseSensitive']) {
            // Compile with the plain operator, bypassing the ilike rewrite above.
            return sprintf(
                '%s::text %s %s',
                $this->wrap($where['column']),
                $where['not'] ? 'not like' : 'like',
                $this->parameter($where['value'])
            );
        }

        return parent::whereLike($query, $where);
    }
}
