-- Phone Power v2: CPU and GPU readings, commands, and moving a phone from the page to the app.
alter table public.phonepower_devices
  add column gpu_speed double precision not null default 0,
  add column gpu_name text,
  add column gpu_hz double precision,
  add column cpu_name text,
  add column cpu_hz double precision,
  add column model text,
  add column temp real,
  add column battery_wh real,
  add column note text,
  add column source text not null default 'page',
  add column paused boolean not null default false,
  add column move_hash text unique,
  add column move_exp timestamptz;

create function public.phonepower_num(p jsonb, k text, top double precision) returns double precision
language sql immutable set search_path = '' as $$
  select case when jsonb_typeof(p -> k) = 'number' and (p ->> k)::numeric > 0 and (p ->> k)::numeric < top::numeric then (p ->> k)::double precision end
$$;

-- The v1 check in stays for pages that are still open. This one carries everything and brings back the orders.
create function public.phonepower_report(p_token text, p jsonb) returns jsonb language plpgsql security definer set search_path = '' as $$
declare r record; cpu double precision := public.phonepower_num(p, 'cpu', 1e11); gpu double precision := public.phonepower_num(p, 'gpu', 1e13);
begin
  if length(p::text) > 4000 then raise exception 'Too big.' using errcode = 'PT400'; end if;
  update public.phonepower_devices set seen = now(), busy = coalesce(p ->> 'busy' = 'true', false),
    source = case when p ->> 'source' = 'app' then 'app' else 'page' end,
    battery = public.phonepower_num(p, 'battery', 100.5)::real, charging = (p ->> 'charging' = 'true'),
    temp = public.phonepower_num(p, 'temp', 150)::real,
    battery_wh = public.phonepower_num(p, 'battery_wh', 200)::real,
    note = nullif(left(public.phonepower_clean(p ->> 'note'), 24), ''),
    speed = coalesce(cpu, speed), gpu_speed = coalesce(gpu, gpu_speed),
    measured_at = case when cpu is null and gpu is null then measured_at else now() end,
    cores = coalesce(public.phonepower_num(p, 'cores', 257)::int, cores),
    cpu_hz = coalesce(public.phonepower_num(p, 'cpu_hz', 1e13), cpu_hz),
    gpu_hz = coalesce(public.phonepower_num(p, 'gpu_hz', 1e11), gpu_hz),
    cpu_name = coalesce(nullif(left(regexp_replace(p ->> 'cpu_name', '[[:cntrl:]]', '', 'g'), 80), ''), cpu_name),
    gpu_name = coalesce(nullif(left(regexp_replace(p ->> 'gpu_name', '[[:cntrl:]]', '', 'g'), 80), ''), gpu_name),
    model = coalesce(nullif(left(regexp_replace(p ->> 'model', '[[:cntrl:]]', '', 'g'), 60), ''), model)
  where token_hash = public.phonepower_hash(p_token) returning name, ask, paused into r;
  if not found then raise exception 'This phone was removed from the fleet.' using errcode = 'PT401'; end if;
  return jsonb_build_object('name', r.name, 'ask', floor(extract(epoch from r.ask) * 1000), 'paused', r.paused);
end $$;

-- The whole list of orders: measure, pause, resume. p_id null means every phone in the fleet.
create function public.phonepower_command(p_do text, p_id uuid default null) returns int language plpgsql security definer set search_path = '' as $$
declare me uuid := public.phonepower_me(); n int;
begin
  if p_do is null or p_do not in ('measure', 'pause', 'resume') then raise exception 'No such command.' using errcode = 'PT400'; end if;
  update public.phonepower_devices set
    ask = case when p_do = 'measure' then now() else ask end,
    paused = case p_do when 'pause' then true when 'resume' then false else paused end
  where user_id = me and (p_id is null or id = p_id);
  get diagnostics n = row_count; return n;
end $$;

-- Page to app: the page gets a code that works once for five minutes, and the app trades it for a new key.
create function public.phonepower_move(p_token text) returns jsonb language plpgsql security definer set search_path = '' as $$
declare c text := encode(extensions.gen_random_bytes(16), 'hex');
begin
  update public.phonepower_devices set move_hash = public.phonepower_hash(c), move_exp = now() + interval '5 minutes'
  where token_hash = public.phonepower_hash(p_token);
  if not found then raise exception 'This phone was removed from the fleet.' using errcode = 'PT401'; end if;
  return jsonb_build_object('code', c);
end $$;
create function public.phonepower_claim(p_code text) returns jsonb language plpgsql security definer set search_path = '' as $$
declare tok text := replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', ''); r record;
begin
  update public.phonepower_devices set token_hash = public.phonepower_hash(tok), move_hash = null, move_exp = null, source = 'app'
  where move_hash = public.phonepower_hash(p_code) and move_exp > now() returning id, name into r;
  if not found then raise exception 'That link ran out. Tap Move to the app again.' using errcode = 'PT400'; end if;
  return jsonb_build_object('token', tok, 'id', r.id, 'name', r.name);
end $$;

create or replace function public.phonepower_fleet() returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare me uuid := public.phonepower_me();
begin
  return (with d as (
    select *, coalesce(seen > now() - interval '25 seconds', false) as online from public.phonepower_devices where user_id = me
  ) select jsonb_build_object(
    'online', count(*) filter (where online), 'total', count(*),
    'power', coalesce(sum(speed) filter (where online and not paused), 0), 'known', coalesce(sum(speed), 0),
    'gpu', coalesce(sum(gpu_speed) filter (where online and not paused), 0), 'gpu_known', coalesce(sum(gpu_speed), 0),
    'cycles', coalesce(sum(cpu_hz) filter (where online and not paused), 0),
    'battery_wh', coalesce(sum(battery_wh) filter (where online), 0), 'battery', avg(battery) filter (where online),
    'devices', coalesce(jsonb_agg(jsonb_build_object('id', id, 'name', name, 'speed', speed, 'cores', cores,
      'online', online, 'busy', online and busy, 'battery', case when online then battery end,
      'charging', case when online then charging end, 'temp', case when online then temp end, 'note', case when online then note end,
      'battery_wh', case when online then battery_wh end,
      'gpu', gpu_speed, 'gpu_name', gpu_name, 'gpu_hz', gpu_hz, 'cpu_name', cpu_name, 'cpu_hz', cpu_hz, 'model', model,
      'source', source, 'paused', paused) order by added, id), '[]')) from d);
end $$;

revoke execute on function public.phonepower_num(jsonb, text, double precision) from public, anon, authenticated;
revoke execute on function public.phonepower_command(text, uuid) from public, anon;
