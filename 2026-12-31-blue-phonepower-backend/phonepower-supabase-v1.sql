-- Phone Power, its own section inside the shared MTG Projects database.
-- Every name starts with phonepower_. Nothing outside that prefix is touched.
create table public.phonepower_devices (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  token_hash text not null unique,
  name text not null,
  speed double precision not null default 0,
  cores int not null default 0,
  measured_at timestamptz,
  ask timestamptz not null default now(),
  seen timestamptz,
  busy boolean not null default false,
  battery real,
  charging boolean,
  added timestamptz not null default now()
);
create index phonepower_devices_user on public.phonepower_devices(user_id);
create table public.phonepower_codes (
  user_id uuid primary key references auth.users(id) on delete cascade,
  code text not null unique,
  exp timestamptz not null
);
-- No policies on purpose: the tables are reachable only through the functions below.
alter table public.phonepower_devices enable row level security;
alter table public.phonepower_codes enable row level security;
revoke all on public.phonepower_devices, public.phonepower_codes from anon, authenticated;

create function public.phonepower_me() returns uuid language plpgsql stable set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'Sign in again.' using errcode = 'PT401'; end if;
  return auth.uid();
end $$;

create function public.phonepower_clean(t text) returns text language sql immutable set search_path = '' as $$
  select left(btrim(regexp_replace(coalesce(t, ''), '[[:cntrl:]]', '', 'g')), 24)
$$;

create function public.phonepower_hash(t text) returns text language sql immutable set search_path = '' as $$
  select encode(sha256(convert_to(coalesce(t, ''), 'UTF8')), 'hex')
$$;

create function public.phonepower_new_device(owner uuid, dname text) returns jsonb language plpgsql security definer set search_path = '' as $$
declare tok text := replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', ''); did uuid;
begin
  perform pg_advisory_xact_lock(hashtextextended('phonepower' || owner::text, 0));
  if (select count(*) from public.phonepower_devices where user_id = owner) >= 200 then
    raise exception 'This fleet is full.' using errcode = 'PT400';
  end if;
  insert into public.phonepower_devices(user_id, token_hash, name)
  values (owner, public.phonepower_hash(tok), coalesce(nullif(public.phonepower_clean(dname), ''), 'Phone')) returning id into did;
  return jsonb_build_object('token', tok, 'id', did);
end $$;

create function public.phonepower_code() returns jsonb language plpgsql security definer set search_path = '' as $$
declare me uuid := public.phonepower_me(); b bytea := extensions.gen_random_bytes(8); c text := '';
begin
  for i in 0..7 loop c := c || substr('ABCDEFGHJKMNPQRSTUVWXYZ23456789', get_byte(b, i) % 31 + 1, 1); end loop;
  insert into public.phonepower_codes values (me, c, now() + interval '10 minutes')
  on conflict (user_id) do update set code = excluded.code, exp = excluded.exp;
  return jsonb_build_object('code', c);
end $$;

create function public.phonepower_join(p_code text, p_name text) returns jsonb language plpgsql security definer set search_path = '' as $$
declare owner uuid;
begin
  select user_id into owner from public.phonepower_codes
  where code = regexp_replace(upper(p_code), '[^A-Z0-9]', '', 'g') and exp > now();
  if owner is null then raise exception 'That code is wrong or ran out. Make a new one.' using errcode = 'PT400'; end if;
  return public.phonepower_new_device(owner, p_name);
end $$;

create function public.phonepower_join_self(p_name text) returns jsonb language plpgsql security definer set search_path = '' as $$
begin return public.phonepower_new_device(public.phonepower_me(), p_name); end $$;

create function public.phonepower_beat(p_token text, p_busy boolean, p_battery real default null, p_charging boolean default null,
  p_speed double precision default null, p_cores int default null) returns jsonb language plpgsql security definer set search_path = '' as $$
declare r record; good boolean := coalesce(p_speed > 0 and p_speed < 1e11, false);
begin
  update public.phonepower_devices set seen = now(), busy = coalesce(p_busy, false),
    battery = case when p_battery between 0 and 100 then p_battery end, charging = p_charging,
    speed = case when good then p_speed else speed end,
    cores = case when good then least(greatest(coalesce(p_cores, 0), 0), 256) else cores end,
    measured_at = case when good then now() else measured_at end
  where token_hash = public.phonepower_hash(p_token) returning name, ask into r;
  if not found then raise exception 'This phone was removed from the fleet.' using errcode = 'PT401'; end if;
  return jsonb_build_object('name', r.name, 'ask', floor(extract(epoch from r.ask) * 1000));
end $$;

create function public.phonepower_pause(p_token text) returns void language sql security definer set search_path = '' as $$
  update public.phonepower_devices set seen = null, busy = false where token_hash = public.phonepower_hash(p_token)
$$;
create function public.phonepower_leave(p_token text) returns void language sql security definer set search_path = '' as $$
  delete from public.phonepower_devices where token_hash = public.phonepower_hash(p_token)
$$;

create function public.phonepower_fleet() returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare me uuid := public.phonepower_me();
begin
  return (with d as (
    select *, coalesce(seen > now() - interval '25 seconds', false) as online from public.phonepower_devices where user_id = me
  ) select jsonb_build_object(
    'online', count(*) filter (where online), 'total', count(*),
    'power', coalesce(sum(speed) filter (where online), 0), 'known', coalesce(sum(speed), 0),
    'devices', coalesce(jsonb_agg(jsonb_build_object('id', id, 'name', name, 'speed', speed, 'cores', cores,
      'online', online, 'busy', online and busy, 'battery', case when online then battery end,
      'charging', case when online then charging end) order by added, id), '[]')) from d);
end $$;

create function public.phonepower_measure() returns void language plpgsql security definer set search_path = '' as $$
begin update public.phonepower_devices set ask = now() where user_id = public.phonepower_me(); end $$;
create function public.phonepower_rename(p_id uuid, p_name text) returns void language plpgsql security definer set search_path = '' as $$
begin update public.phonepower_devices set name = coalesce(nullif(public.phonepower_clean(p_name), ''), name)
  where id = p_id and user_id = public.phonepower_me(); end $$;
create function public.phonepower_remove(p_id uuid) returns void language plpgsql security definer set search_path = '' as $$
begin delete from public.phonepower_devices where id = p_id and user_id = public.phonepower_me(); end $$;

revoke execute on function public.phonepower_me(), public.phonepower_clean(text), public.phonepower_hash(text),
  public.phonepower_new_device(uuid, text) from public, anon, authenticated;
revoke execute on function public.phonepower_code(), public.phonepower_join_self(text), public.phonepower_fleet(),
  public.phonepower_measure(), public.phonepower_rename(uuid, text), public.phonepower_remove(uuid) from public, anon;
