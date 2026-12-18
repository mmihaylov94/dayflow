// Structural comparison of two schemas in the same database (F001, C8). Each schema is read on
// one dedicated connection inside one read-only transaction with `SET LOCAL search_path` to that
// schema, so PostgreSQL itself prints references inside it without a schema name; no text is
// rewritten. `_prisma_migrations` is left out only through dependency on that table's OID: its
// row and array types (typrelid, typelem), its indexes (indrelid) and constraints (conrelid). It
// is checked on its own (migrationTable). Besides structure, privileges (relacl, attacl, proacl and
// the schema's nspacl), storage options (reloptions of tables and indexes), persistence, replica
// identity, partitioning, inheritance parents, column storage and compression, and comments are
// compared. ACLs name roles, never schemas. The schema's own identity comes from the catalog (its
// OID), never from its name.
import { Client } from 'pg';

import { RUN_SCHEMA_PATTERN, SafetyError } from './database-target.js';

export type Catalog = Record<string, string[]>;

/** `_prisma_migrations` of the schema ($1) as the set `mig`; empty when the table is absent. */
const SCOPE = `WITH ns AS (SELECT oid FROM pg_namespace WHERE nspname = $1),
  mig AS (SELECT c.oid FROM pg_class c JOIN ns ON c.relnamespace = ns.oid WHERE c.relname = '_prisma_migrations' AND c.relkind = 'r'),
  migtypes AS (SELECT t.oid FROM pg_type t WHERE t.typrelid IN (SELECT oid FROM mig))`;

/** One query per section; each returns one text column `line` per object, starting with its name. */
export const CATALOG_QUERIES: Record<string, string> = {
  relations: `SELECT format('relation %s kind=%s persistence=%s replica_identity=%s rls=%s force_rls=%s options=%s acl=%s partition=%s partition_bound=%s partition_key=%s parents=%s',
        c.relname, c.relkind, c.relpersistence, c.relreplident, c.relrowsecurity, c.relforcerowsecurity, c.reloptions, c.relacl,
        c.relispartition, pg_get_expr(c.relpartbound, c.oid), CASE WHEN c.relkind = 'p' THEN pg_get_partkeydef(c.oid) END,
        array(SELECT inh.inhparent::regclass::text FROM pg_inherits inh WHERE inh.inhrelid = c.oid ORDER BY inh.inhseqno)) AS line
    FROM pg_class c JOIN ns ON c.relnamespace = ns.oid
    WHERE c.oid NOT IN (SELECT oid FROM mig)
      AND NOT EXISTS (SELECT 1 FROM pg_index i WHERE i.indexrelid = c.oid AND i.indrelid IN (SELECT oid FROM mig))`,
  columns: `SELECT format('column %s.%s position=%s type=%s not_null=%s identity=%s generated=%s storage=%s compression=%s acl=%s collation=%s default=%s',
        c.relname, a.attname, row_number() OVER (PARTITION BY c.oid ORDER BY a.attnum), format_type(a.atttypid, a.atttypmod),
        a.attnotnull, a.attidentity, a.attgenerated, a.attstorage, a.attcompression, a.attacl,
        CASE WHEN a.attcollation <> 0 AND a.attcollation <> t.typcollation THEN co.collname END,
        pg_get_expr(d.adbin, d.adrelid)) AS line
    FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid JOIN ns ON c.relnamespace = ns.oid
      JOIN pg_type t ON t.oid = a.atttypid
      LEFT JOIN pg_collation co ON co.oid = a.attcollation
      LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
    WHERE a.attnum > 0 AND NOT a.attisdropped AND c.relkind IN ('r', 'p', 'v', 'm', 'f', 'c') AND c.oid NOT IN (SELECT oid FROM mig)`,
  constraints: `SELECT format('constraint %s on %s type=%s deferrable=%s deferred=%s validated=%s definition=%s',
        con.conname, COALESCE(cl.relname, ty.typname), con.contype, con.condeferrable, con.condeferred, con.convalidated,
        pg_get_constraintdef(con.oid, true)) AS line
    FROM pg_constraint con JOIN ns ON con.connamespace = ns.oid
      LEFT JOIN pg_class cl ON cl.oid = con.conrelid LEFT JOIN pg_type ty ON ty.oid = con.contypid
    WHERE con.conrelid NOT IN (SELECT oid FROM mig)`,
  indexes: `SELECT format('index %s on %s method=%s unique=%s primary=%s nulls_not_distinct=%s key_columns=%s columns=%s opclasses=%s options=%s expressions=%s predicate=%s storage_options=%s',
        ic.relname, tc.relname, am.amname, i.indisunique, i.indisprimary, i.indnullsnotdistinct, i.indnkeyatts,
        array(SELECT COALESCE(a.attname::text, '<expression>') FROM unnest(i.indkey::int2[]) WITH ORDINALITY k(attnum, ord)
              LEFT JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = k.attnum AND k.attnum <> 0 ORDER BY k.ord),
        array(SELECT opc.opcname || CASE WHEN opc.opcdefault THEN ' (default)' ELSE '' END
              FROM unnest(i.indclass::oid[]) WITH ORDINALITY k(opc, ord) JOIN pg_opclass opc ON opc.oid = k.opc ORDER BY k.ord),
        i.indoption::int2[], pg_get_expr(i.indexprs, i.indrelid), pg_get_expr(i.indpred, i.indrelid), ic.reloptions) AS line
    FROM pg_index i JOIN pg_class ic ON ic.oid = i.indexrelid JOIN ns ON ic.relnamespace = ns.oid
      JOIN pg_class tc ON tc.oid = i.indrelid JOIN pg_am am ON am.oid = ic.relam
    WHERE i.indrelid NOT IN (SELECT oid FROM mig)`,
  sequences: `SELECT format('sequence %s type=%s start=%s increment=%s min=%s max=%s cache=%s cycle=%s owned_by=%s',
        c.relname, format_type(s.seqtypid, NULL), s.seqstart, s.seqincrement, s.seqmin, s.seqmax, s.seqcache, s.seqcycle,
        (SELECT oc.relname || '.' || oa.attname FROM pg_depend dep JOIN pg_class oc ON oc.oid = dep.refobjid
           JOIN pg_attribute oa ON oa.attrelid = dep.refobjid AND oa.attnum = dep.refobjsubid
         WHERE dep.classid = 'pg_class'::regclass AND dep.objid = c.oid AND dep.deptype IN ('a', 'i') LIMIT 1)) AS line
    FROM pg_sequence s JOIN pg_class c ON c.oid = s.seqrelid JOIN ns ON c.relnamespace = ns.oid`,
  enums: `SELECT format('enum %s labels=%s', t.typname, array(SELECT e.enumlabel FROM pg_enum e WHERE e.enumtypid = t.oid ORDER BY e.enumsortorder)) AS line
    FROM pg_type t JOIN ns ON t.typnamespace = ns.oid WHERE t.typtype = 'e'`,
  functions: `SELECT format('function %s(%s) kind=%s returns=%s language=%s volatility=%s strict=%s security_definer=%s acl=%s source_md5=%s',
        p.proname, pg_get_function_identity_arguments(p.oid), p.prokind, pg_get_function_result(p.oid), l.lanname,
        p.provolatile, p.proisstrict, p.prosecdef, p.proacl, md5(p.prosrc)) AS line
    FROM pg_proc p JOIN ns ON p.pronamespace = ns.oid JOIN pg_language l ON l.oid = p.prolang`,
  triggers: `SELECT format('trigger %s on %s enabled=%s definition=%s', tg.tgname, c.relname, tg.tgenabled, pg_get_triggerdef(tg.oid, true)) AS line
    FROM pg_trigger tg JOIN pg_class c ON c.oid = tg.tgrelid JOIN ns ON c.relnamespace = ns.oid
    WHERE NOT tg.tgisinternal AND tg.tgrelid NOT IN (SELECT oid FROM mig)`,
  views: `SELECT format('view %s kind=%s definition=%s', c.relname, c.relkind, pg_get_viewdef(c.oid, true)) AS line
    FROM pg_class c JOIN ns ON c.relnamespace = ns.oid WHERE c.relkind IN ('v', 'm')`,
  policies: `SELECT format('policy %s on %s command=%s permissive=%s roles=%s using=%s check=%s', pol.polname, c.relname, pol.polcmd, pol.polpermissive,
        array(SELECT CASE WHEN r = 0 THEN 'public' ELSE pg_get_userbyid(r)::text END FROM unnest(pol.polroles) r ORDER BY 1),
        pg_get_expr(pol.polqual, pol.polrelid), pg_get_expr(pol.polwithcheck, pol.polrelid)) AS line
    FROM pg_policy pol JOIN pg_class c ON c.oid = pol.polrelid JOIN ns ON c.relnamespace = ns.oid
    WHERE pol.polrelid NOT IN (SELECT oid FROM mig)`,
  rules: `SELECT format('rule %s on %s definition=%s', r.rulename, c.relname, pg_get_ruledef(r.oid, true)) AS line
    FROM pg_rewrite r JOIN pg_class c ON c.oid = r.ev_class JOIN ns ON c.relnamespace = ns.oid
    WHERE NOT (c.relkind IN ('v', 'm') AND r.ev_type = '1' AND r.is_instead) AND r.ev_class NOT IN (SELECT oid FROM mig)`,
  extensions: `SELECT format('extension %s version=%s', e.extname, e.extversion) AS line FROM pg_extension e JOIN ns ON e.extnamespace = ns.oid`,
  // The schema itself, identified by the catalog (ns), so its name never appears.
  schema: `SELECT format('schema acl=%s comment=%s', n.nspacl, obj_description(n.oid, 'pg_namespace')) AS line
    FROM pg_namespace n JOIN ns ON n.oid = ns.oid`,
  comments: `SELECT format('comment on %s: %s', x.object, x.description) AS line FROM (
      SELECT CASE WHEN d.objsubid = 0 THEN format('relation %s', c.relname) ELSE format('column %s.%s', c.relname, a.attname) END AS object, d.description
      FROM pg_description d JOIN pg_class c ON d.classoid = 'pg_class'::regclass AND d.objoid = c.oid JOIN ns ON c.relnamespace = ns.oid
        LEFT JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum = d.objsubid AND d.objsubid > 0
      WHERE c.oid NOT IN (SELECT oid FROM mig)
        AND NOT EXISTS (SELECT 1 FROM pg_index i WHERE i.indexrelid = c.oid AND i.indrelid IN (SELECT oid FROM mig))
      UNION ALL
      SELECT format('constraint %s on %s', con.conname, COALESCE(cl.relname, ty.typname)), d.description
      FROM pg_description d JOIN pg_constraint con ON d.classoid = 'pg_constraint'::regclass AND d.objoid = con.oid JOIN ns ON con.connamespace = ns.oid
        LEFT JOIN pg_class cl ON cl.oid = con.conrelid LEFT JOIN pg_type ty ON ty.oid = con.contypid
      WHERE con.conrelid NOT IN (SELECT oid FROM mig)
      UNION ALL
      SELECT format('function %s(%s)', p.proname, pg_get_function_identity_arguments(p.oid)), d.description
      FROM pg_description d JOIN pg_proc p ON d.classoid = 'pg_proc'::regclass AND d.objoid = p.oid JOIN ns ON p.pronamespace = ns.oid
      UNION ALL
      SELECT format('type %s', t.typname), d.description
      FROM pg_description d JOIN pg_type t ON d.classoid = 'pg_type'::regclass AND d.objoid = t.oid JOIN ns ON t.typnamespace = ns.oid
      WHERE t.typrelid NOT IN (SELECT oid FROM mig) AND t.typelem NOT IN (SELECT oid FROM migtypes)
    ) x`,
  // Catch-all: every object of these kinds in the schema by name and kind, so an object kind the
  // sections above do not describe still shows up.
  all: `SELECT format('class %s kind=%s', c.relname, c.relkind) AS line FROM pg_class c JOIN ns ON c.relnamespace = ns.oid
      WHERE c.oid NOT IN (SELECT oid FROM mig)
        AND NOT EXISTS (SELECT 1 FROM pg_index i WHERE i.indexrelid = c.oid AND i.indrelid IN (SELECT oid FROM mig))
    UNION ALL SELECT format('type %s kind=%s', t.typname, t.typtype) FROM pg_type t JOIN ns ON t.typnamespace = ns.oid
      WHERE t.typrelid NOT IN (SELECT oid FROM mig) AND t.typelem NOT IN (SELECT oid FROM migtypes)
    UNION ALL SELECT format('proc %s kind=%s', p.proname, p.prokind) FROM pg_proc p JOIN ns ON p.pronamespace = ns.oid
    UNION ALL SELECT format('collation %s', o.collname) FROM pg_collation o JOIN ns ON o.collnamespace = ns.oid
    UNION ALL SELECT format('operator %s', o.oprname) FROM pg_operator o JOIN ns ON o.oprnamespace = ns.oid
    UNION ALL SELECT format('operator class %s', o.opcname) FROM pg_opclass o JOIN ns ON o.opcnamespace = ns.oid
    UNION ALL SELECT format('operator family %s', o.opfname) FROM pg_opfamily o JOIN ns ON o.opfnamespace = ns.oid
    UNION ALL SELECT format('conversion %s', o.conname) FROM pg_conversion o JOIN ns ON o.connamespace = ns.oid
    UNION ALL SELECT format('statistics %s', o.stxname) FROM pg_statistic_ext o JOIN ns ON o.stxnamespace = ns.oid
      WHERE o.stxrelid NOT IN (SELECT oid FROM mig)
    UNION ALL SELECT format('text search configuration %s', o.cfgname) FROM pg_ts_config o JOIN ns ON o.cfgnamespace = ns.oid
    UNION ALL SELECT format('text search dictionary %s', o.dictname) FROM pg_ts_dict o JOIN ns ON o.dictnamespace = ns.oid
    UNION ALL SELECT format('policy %s', pol.polname) FROM pg_policy pol JOIN pg_class c ON c.oid = pol.polrelid JOIN ns ON c.relnamespace = ns.oid
      WHERE pol.polrelid NOT IN (SELECT oid FROM mig)
    UNION ALL SELECT format('rule %s', r.rulename) FROM pg_rewrite r JOIN pg_class c ON c.oid = r.ev_class JOIN ns ON c.relnamespace = ns.oid
      WHERE r.ev_class NOT IN (SELECT oid FROM mig)
    UNION ALL SELECT format('extension %s', e.extname) FROM pg_extension e JOIN ns ON e.extnamespace = ns.oid`,
};

/** A run schema, or `public` (the container-only production layout), as an SQL identifier. */
export function catalogSchemaIdentifier(name: string): string {
  if (name !== 'public' && !RUN_SCHEMA_PATTERN.test(name)) throw new SafetyError(`"${name}" is not a schema the comparison may read.`);
  return `"${name}"`;
}

/** Reads the structure of `schema` through `url` (dayflow_test) on its own connection. */
export async function readCatalog(url: string, schema: string): Promise<Catalog> {
  catalogSchemaIdentifier(schema);
  const client = new Client({ connectionString: url });
  client.on('error', () => undefined);
  await client.connect();
  try {
    await client.query('BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY');
    await client.query("SELECT set_config('search_path', quote_ident($1), true)", [schema]);
    const catalog: Catalog = {};
    for (const [section, sql] of Object.entries(CATALOG_QUERIES)) {
      const { rows } = await client.query<{ line: string }>(`${SCOPE} ${sql}`, [schema]);
      catalog[section] = rows.map((row) => row.line).sort();
    }
    await client.query('ROLLBACK');
    return catalog;
  } finally {
    await client.end();
  }
}

/** Every line present in only one catalog, as "<section>: only in <label>: <line>". */
export function diffCatalogs(left: Catalog, right: Catalog, leftLabel: string, rightLabel: string): string[] {
  const differences: string[] = [];
  for (const section of new Set([...Object.keys(left), ...Object.keys(right)])) {
    const a = new Set(left[section] ?? []);
    const b = new Set(right[section] ?? []);
    for (const line of a) if (!b.has(line)) differences.push(`${section}: only in ${leftLabel}: ${line}`);
    for (const line of b) if (!a.has(line)) differences.push(`${section}: only in ${rightLabel}: ${line}`);
  }
  return differences;
}

export interface MigrationRow {
  migration_name: string;
  finished: boolean;
  rolled_back: boolean;
}

/** The rows of `<schema>._prisma_migrations`, or undefined when the table does not exist. */
export async function migrationTable(url: string, schema: string): Promise<MigrationRow[] | undefined> {
  const identifier = catalogSchemaIdentifier(schema);
  const client = new Client({ connectionString: url });
  client.on('error', () => undefined);
  await client.connect();
  try {
    const present = await client.query<{ present: boolean }>(
      "SELECT to_regclass(format('%I._prisma_migrations', $1::text)) IS NOT NULL AS present",
      [schema],
    );
    if (present.rows[0]?.present !== true) return undefined;
    const { rows } = await client.query<MigrationRow>(
      `SELECT migration_name, finished_at IS NOT NULL AS finished, rolled_back_at IS NOT NULL AS rolled_back
       FROM ${identifier}._prisma_migrations ORDER BY migration_name`,
    );
    return rows;
  } finally {
    await client.end();
  }
}
