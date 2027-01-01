-- ============================================================================
-- EchoAssist — Supabase PostgreSQL Schema, RLS Policies, Realtime & Storage
-- Strict Backend Lock: SUPABASE ONLY (No Firebase Firestore / Auth / Storage)
-- ============================================================================

create extension if not exists "pgcrypto";

-- ----------------------------------------------------------------------------
-- 1. PROFILES
-- ----------------------------------------------------------------------------
create table if not exists public.profiles (
    id uuid primary key references auth.users(id) on delete cascade,
    phone text not null,
    display_name text not null default 'EchoAssist User',
    preferred_languages text[] not null default array['en-IN', 'te-IN', 'hi-IN'],
    voice_id text not null default 'kavitha',
    ai_disclosure_enabled boolean not null default true,
    created_at timestamptz not null default now()
);

alter table public.profiles enable row level security;

create policy "Users can view own profile"
    on public.profiles for select
    using (auth.uid() = id);

create policy "Users can insert own profile"
    on public.profiles for insert
    with check (auth.uid() = id);

create policy "Users can update own profile"
    on public.profiles for update
    using (auth.uid() = id)
    with check (auth.uid() = id);

create policy "Users can delete own profile"
    on public.profiles for delete
    using (auth.uid() = id);

-- ----------------------------------------------------------------------------
-- 2. USER RULES
-- ----------------------------------------------------------------------------
create table if not exists public.user_rules (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null unique references public.profiles(id) on delete cascade,
    screen_unknown boolean not null default true,
    screen_saved_on_decline boolean not null default true,
    bypass_vip boolean not null default true,
    ai_screening_enabled boolean not null default true,
    custom_instructions text not null default 'I am usually in college lectures 9 AM - 4 PM. If it is a delivery, ask them to leave it at the gate. Ask callers to message on WhatsApp unless urgent.',
    updated_at timestamptz not null default now()
);

alter table public.user_rules enable row level security;

create policy "Users can manage own rules"
    on public.user_rules for all
    using (auth.uid() = user_id)
    with check (auth.uid() = user_id);

-- ----------------------------------------------------------------------------
-- 3. VIP CONTACTS
-- ----------------------------------------------------------------------------
create table if not exists public.vip_contacts (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles(id) on delete cascade,
    name text not null,
    phone text not null,
    bypass_ai boolean not null default true,
    created_at timestamptz not null default now()
);

alter table public.vip_contacts enable row level security;

create policy "Users can manage own vip contacts"
    on public.vip_contacts for all
    using (auth.uid() = user_id)
    with check (auth.uid() = user_id);

create index if not exists idx_vip_contacts_user_id on public.vip_contacts(user_id);

-- ----------------------------------------------------------------------------
-- 4. CALLS
-- ----------------------------------------------------------------------------
create table if not exists public.calls (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles(id) on delete cascade,
    caller_name text,
    caller_number text not null,
    category text not null default 'Unknown'
        check (category in ('Important', 'Delivery', 'Spam', 'Work', 'Personal', 'Sales', 'Saved', 'Unknown')),
    status text not null default 'completed'
        check (status in ('ringing', 'screening', 'taken_over', 'completed', 'missed', 'bypassed')),
    duration_sec integer not null default 0,
    recording_path text,
    language text not null default 'en-IN',
    created_at timestamptz not null default now()
);

alter table public.calls enable row level security;

create policy "Users can manage own calls"
    on public.calls for all
    using (auth.uid() = user_id)
    with check (auth.uid() = user_id);

create index if not exists idx_calls_user_created on public.calls(user_id, created_at desc);

-- ----------------------------------------------------------------------------
-- 5. TRANSCRIPT TURNS (REALTIME ENABLED)
-- ----------------------------------------------------------------------------
create table if not exists public.transcript_turns (
    id uuid primary key default gen_random_uuid(),
    call_id uuid not null references public.calls(id) on delete cascade,
    speaker text not null check (speaker in ('caller', 'ai', 'user', 'system')),
    message text not null,
    created_at timestamptz not null default now()
);

alter table public.transcript_turns enable row level security;

create policy "Users can read turns for own calls"
    on public.transcript_turns for select
    using (
        exists (
            select 1 from public.calls c
            where c.id = transcript_turns.call_id and c.user_id = auth.uid()
        )
    );

create policy "Users can insert turns for own calls"
    on public.transcript_turns for insert
    with check (
        exists (
            select 1 from public.calls c
            where c.id = transcript_turns.call_id and c.user_id = auth.uid()
        )
    );

create policy "Users can delete turns for own calls"
    on public.transcript_turns for delete
    using (
        exists (
            select 1 from public.calls c
            where c.id = transcript_turns.call_id and c.user_id = auth.uid()
        )
    );

create index if not exists idx_transcript_turns_call_created on public.transcript_turns(call_id, created_at asc);

-- Enable Supabase Realtime on transcript_turns
alter publication supabase_realtime add table public.transcript_turns;

-- ----------------------------------------------------------------------------
-- 6. CALL SUMMARIES
-- ----------------------------------------------------------------------------
create table if not exists public.call_summaries (
    id uuid primary key default gen_random_uuid(),
    call_id uuid not null unique references public.calls(id) on delete cascade,
    purpose text not null,
    key_details jsonb not null default '[]'::jsonb,
    action_items jsonb not null default '[]'::jsonb,
    sentiment text not null default 'neutral'
        check (sentiment in ('positive', 'neutral', 'urgent', 'negative', 'suspicious')),
    created_at timestamptz not null default now()
);

alter table public.call_summaries enable row level security;

create policy "Users can manage summaries for own calls"
    on public.call_summaries for all
    using (
        exists (
            select 1 from public.calls c
            where c.id = call_summaries.call_id and c.user_id = auth.uid()
        )
    )
    with check (
        exists (
            select 1 from public.calls c
            where c.id = call_summaries.call_id and c.user_id = auth.uid()
        )
    );

-- ----------------------------------------------------------------------------
-- 7. AUTO-PROVISION PROFILE & DEFAULT RULES ON AUTH SIGNUP
-- ----------------------------------------------------------------------------
create or replace function public.handle_new_user()
returns trigger
language plpgsql
security definer set search_path = public
as $$
begin
    insert into public.profiles (id, phone, display_name)
    values (new.id, coalesce(new.phone, ''), 'EchoAssist User')
    on conflict (id) do nothing;

    insert into public.user_rules (user_id)
    values (new.id)
    on conflict (user_id) do nothing;

    return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
    after insert on auth.users
    for each row execute procedure public.handle_new_user();

-- ----------------------------------------------------------------------------
-- 8. DPDP ACCOUNT DATA DELETION RPC
-- ----------------------------------------------------------------------------
create or replace function public.delete_my_echoassist_data()
returns void
language plpgsql
security definer set search_path = public
as $$
declare
    uid uuid := auth.uid();
begin
    if uid is null then
        raise exception 'Not authenticated';
    end if;
    delete from public.calls where user_id = uid;
    delete from public.vip_contacts where user_id = uid;
    delete from public.user_rules where user_id = uid;
    delete from public.profiles where id = uid;
end;
$$;

-- ----------------------------------------------------------------------------
-- 9. SUPABASE STORAGE BUCKET FOR ENCRYPTED CALL RECORDINGS
-- ----------------------------------------------------------------------------
insert into storage.buckets (id, name, public)
values ('recordings', 'recordings', false)
on conflict (id) do nothing;

create policy "Users can view own recordings"
    on storage.objects for select
    using (bucket_id = 'recordings' and auth.uid()::text = (storage.foldername(name))[1]);

create policy "Users can upload own recordings"
    on storage.objects for insert
    with check (bucket_id = 'recordings' and auth.uid()::text = (storage.foldername(name))[1]);

create policy "Users can delete own recordings"
    on storage.objects for delete
    using (bucket_id = 'recordings' and auth.uid()::text = (storage.foldername(name))[1]);
