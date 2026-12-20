-- ============================================================================
-- maopdf — Phase 7 Migration: Private In-App APK Auto-Updater (Drive + Supabase)
-- ============================================================================

create table if not exists public.app_releases (
  id uuid primary key default gen_random_uuid(),
  drive_file_id text not null unique,
  file_name text not null,
  version_code integer not null check (version_code > 0),
  version_name text not null,
  release_notes text,
  file_size_bytes bigint check (file_size_bytes is null or file_size_bytes >= 0),
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_app_releases_active_version
  on public.app_releases (is_active, version_code desc);

drop trigger if exists trg_app_releases_updated_at on public.app_releases;
create trigger trg_app_releases_updated_at
before update on public.app_releases
for each row execute function public.set_updated_at();

alter table public.app_releases enable row level security;

grant all on table public.app_releases to service_role;
grant select, update on table public.app_releases to authenticated;

drop policy if exists "Authenticated users view active app releases" on public.app_releases;
create policy "Authenticated users view active app releases"
  on public.app_releases
  for select
  to authenticated
  using (is_active = true);

drop policy if exists "Admin updates app releases" on public.app_releases;
create policy "Admin updates app releases"
  on public.app_releases
  for update
  to authenticated
  using (lower(coalesce(auth.jwt() ->> 'email', '')) = 'jr.lister.2005@gmail.com')
  with check (lower(coalesce(auth.jwt() ->> 'email', '')) = 'jr.lister.2005@gmail.com');
