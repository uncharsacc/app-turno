# Guía Supabase - Mi Turno

Esquema SQL para las tablas necesarias en Supabase (PostgreSQL).

---

## 1. Tabla `profiles` (Perfiles de usuario)

```sql
create table profiles (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    name text not null default '',
    shift_pattern text not null default '9x3',       -- ej: '9x3', '8x5', '12x4'
    start_date date not null default current_date,   -- primer día trabajado
    referral_code text not null unique,              -- código único 8 chars
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

-- Índices
create index idx_profiles_user_id on profiles(user_id);
create index idx_profiles_referral_code on profiles(referral_code);

-- RLS
alter table profiles enable row level security;

create policy "Users can view own profile"
on profiles for select
using (auth.uid() = user_id);

create policy "Users can insert own profile"
on profiles for insert
with check (auth.uid() = user_id);

create policy "Users can update own profile"
on profiles for update
using (auth.uid() = user_id);

create policy "Anyone can view profile by referral_code (for friend invites)"
on profiles for select
using (true);
```

---

## 2. Tabla `friendships` (Conexiones entre amigos)

```sql
create table friendships (
    id uuid primary key default gen_random_uuid(),
    requester_id uuid not null references profiles(id) on delete cascade,
    addressee_id uuid not null references profiles(id) on delete cascade,
    status text not null default 'pending',          -- 'pending', 'accepted', 'declined', 'blocked'
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    unique (requester_id, addressee_id)
);

-- Índices
create index idx_friendships_requester on friendships(requester_id);
create index idx_friendships_addressee on friendships(addressee_id);
create index idx_friendships_status on friendships(status);

-- RLS
alter table friendships enable row level security;

create policy "Users can view their friendships"
on friendships for select
using (auth.uid() in (
    select user_id from profiles where id = requester_id
    union
    select user_id from profiles where id = addressee_id
));

create policy "Users can send friend requests"
on friendships for insert
with check (auth.uid() = (
    select user_id from profiles where id = requester_id
));

create policy "Users can update friendship status (accept/decline)"
on friendships for update
using (auth.uid() = (
    select user_id from profiles where id = addressee_id
));
```

---

## 3. Función helper: generar código de referido único

```sql
create or replace function generate_referral_code()
returns text language plpgsql as $$
declare
    chars text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; -- sin I, O, 0, 1
    code text;
    attempts int := 0;
begin
    loop
        code := '';
        for i in 1..8 loop
            code := code || substr(chars, floor(random() * length(chars) + 1)::int, 1);
        end loop;
        if not exists (select 1 from profiles where referral_code = code) then
            return code;
        end if;
        attempts := attempts + 1;
        if attempts > 10 then
            raise exception 'Could not generate unique referral code after 10 attempts';
        end if;
    end loop;
end;
$$;
```

---

## 4. Trigger: auto-crear perfil al registrar usuario

```sql
create or replace function handle_new_user()
returns trigger language plpgsql security definer as $$
begin
    insert into profiles (user_id, referral_code)
    values (new.id, generate_referral_code())
    on conflict (user_id) do nothing;
    return new;
end;
$$;

create trigger on_auth_user_created
after insert on auth.users
for each row execute function handle_new_user();
```

---

## 5. Trigger: `updated_at` automático

```sql
create or replace function update_updated_at_column()
returns trigger language plpgsql as $$
begin
    new.updated_at = now();
    return new;
end;
$$;

create trigger update_profiles_updated_at
before update on profiles
for each row execute function update_updated_at_column();

create trigger update_friendships_updated_at
before update on friendships
for each row execute function update_updated_at_column();
```

---

## 6. Vista: amigos aceptados con sus turnos (para sincronizar calendario)

```sql
create view accepted_friends as
select
    f.id as friendship_id,
    p1.id as my_profile_id,
    p2.id as friend_profile_id,
    p2.name as friend_name,
    p2.shift_pattern as friend_shift,
    p2.start_date as friend_start_date,
    p2.referral_code as friend_referral_code
from friendships f
join profiles p1 on p1.id = f.requester_id
join profiles p2 on p2.id = f.addressee_id
where f.status = 'accepted'

union all

select
    f.id as friendship_id,
    p2.id as my_profile_id,
    p1.id as friend_profile_id,
    p1.name as friend_name,
    p1.shift_pattern as friend_shift,
    p1.start_date as friend_start_date,
    p1.referral_code as friend_referral_code
from friendships f
join profiles p1 on p1.id = f.requester_id
join profiles p2 on p2.id = f.addressee_id
where f.status = 'accepted';
```

---

## 7. Política RLS para la vista `accepted_friends`

```sql
alter view accepted_friends set (security_invoker = true);

create policy "Users can view their accepted friends"
on accepted_friends for select
using (auth.uid() = (
    select user_id from profiles where id = my_profile_id
));
```

---

## Resumen de migraciones (orden de ejecución)

```bash
# 1. profiles + índices + RLS
# 2. generate_referral_code()
# 3. handle_new_user() trigger
# 4. update_updated_at_column() + triggers
# 5. friendships + índices + RLS
# 6. accepted_friends view + RLS
```

---

## Notas para la app Android

- **Autenticación**: Usa `supabase.auth.signInWithOAuth(OAuthProvider.GOOGLE)` o email/password
- **Perfil**: Al loguearse, el trigger crea el perfil automáticamente con `referral_code` único
- **Leer perfil**: `supabase.from("profiles").select().eq("user_id", auth.currentUser.id).single()`
- **Actualizar perfil**: `supabase.from("profiles").update({name, shift_pattern, start_date}).eq("user_id", ...)`
- **Buscar amigo por código**: `supabase.from("profiles").select().eq("referral_code", code).single()`
- **Enviar solicitud**: Insert en `friendships` con `requester_id` = mi profile, `addressee_id` = profile del amigo, `status` = 'pending'
- **Aceptar solicitud**: Update `friendships` set `status` = 'accepted' where `id` = ... y `addressee_id` = mi profile
- **Ver amigos sincronizados**: `supabase.from("accepted_friends").select().eq("my_profile_id", miProfileId)`

---

## 8. Conexión Android - Supabase

### 8.1 Dependencias Gradle (app/build.gradle.kts)

Agregar a `dependencies {` en `app/build.gradle.kts`:

```kotlin
dependencies {
    // ... dependencias existentes ...

    // Supabase Kotlin Multiplatform / Android
    implementation("io.github.jan-tennert.supabase:postgrest-kt:1.7.0")
    implementation("io.github.jan-tennert.supabase:realtime-kt:1.7.0")
    implementation("io.github.jan-tennert.supabase:gotrue-kt:1.7.0")
    implementation("io.github.jan-tennert.supabase:storage-kt:1.7.0")

    // Serialización JSON (requerido por supabase-kt)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.1")

    // Coroutines (ya está en el proyecto)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
}
```

**Nota**: También agregar el plugin de serialización en el `plugins {` bloque del **mismo** archivo (app/build.gradle.kts):

```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21"  // ← AGREGAR ESTA LÍNEA
}
```

Y en el `build.gradle.kts` **raíz** (proyecto), agregar el repo de Maven Central si no está:

```kotlin
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21" apply false  // ← AGREGAR
}
```

---

### 8.2 Archivo del cliente Supabase (NUEVO: app/src/main/java/cl/miturno/app/SupabaseClient.kt)

Crear este archivo nuevo:

```kotlin
package cl.miturno.app

import io.github.jan_tennert.supabase.Supabase
import io.github.jan_tennert.supabase.postgrest.PostgrestClient
import io.github.jan_tennert.supabase.realtime.RealtimeClient
import io.github.jan_tennert.supabase.gotrue.GotrueClient
import io.github.jan_tennert.supabase.storage.StorageClient
import kotlinx.serialization.json.Json

object SupabaseClient {
    // ─── PEGA TUS CREDENCIALES AQUÍ ───
    private const val SUPABASE_URL = "https://TU_PROYECTO.supabase.co"
    private const val SUPABASE_ANON_KEY = "TU_ANON_KEY_AQUI"
    // ──────────────────────────────────

    private val json = Json { ignoreUnknownKeys = true }

    val client: Supabase = Supabase(
        url = SUPABASE_URL,
        key = SUPABASE_ANON_KEY,
        json = json,
        postgrestBuilder = { PostgrestClient(it, json) },
        realtimeBuilder = { RealtimeClient(it, json) },
        gotrueBuilder = { GotrueClient(it, json) },
        storageBuilder = { StorageClient(it, json) }
    )

    // Helpers de tipado para las tablas
    val profiles = client.postgrest["profiles"]
    val friendships = client.postgrest["friendships"]
    val acceptedFriends = client.postgrest["accepted_friends"]
}
```

---

### 8.3 Dónde pegar SUPABASE_URL y SUPABASE_ANON_KEY

**Archivo**: `app/src/main/java/cl/miturno/app/SupabaseClient.kt`

**Líneas 10-11** (marcadas con comentario `// ─── PEGA TUS CREDENCIALES AQUÍ ───`):

```kotlin
private const val SUPABASE_URL = "https://TU_PROYECTO.supabase.co"
private const val SUPABASE_ANON_KEY = "TU_ANON_KEY_AQUI"
```

Obtén estos valores en: **Supabase Dashboard → Settings → API**
- `SUPABASE_URL` = Project URL
- `SUPABASE_ANON_KEY` = `anon` `public` key (no la `service_role`)

---

## 9. Integración de Referidos y Amistades: Mapeo Actual ↔ Supabase

### 9.1 Archivos y líneas actuales (DataStore local)

| Funcionalidad | Archivo | Líneas | Qué hace hoy |
|---|---|---|---|
| **Generar código referido** | `MainActivity.kt` | 142-145 | `generateReferralCode()` crea código 8 chars local |
| **Guardar/cargar código** | `MainActivity.kt` | 58, 94, 129, 134-139 | DataStore key `REFERRAL_CODE_KEY` |
| **Mostrar mi código** | `MainActivity.kt` | 167, 297, 378 | Lee `vm.referralCode` en FriendsTab y ProfileTab |
| **Copiar código** | `MainActivity.kt` | 300-305, 381-385 | ClipboardManager copia `referralCode` |
| **Regenerar código** | `MainActivity.kt` | 118-121, 387-389 | `regenerateReferralCode()` + botón "Regenerar" |
| **Ingresar código amigo** | `MainActivity.kt` | 160, 311-316 | `friendCode` state + OutlinedTextField (uppercase) |
| **Enviar solicitud** | `MainActivity.kt` | 205, 317-319 | `onSendRequest = { /* TODO */ }` — **STUB** |
| **Perfil (nombre, turno, fecha)** | `MainActivity.kt` | 59-61, 75-82, 103-116 | DataStore keys: `NAME_KEY`, `SHIFT_KEY`, `START_DATE_KEY` |

### 9.2 Qué reemplazar por llamadas Supabase

| Acción actual (DataStore) | Nueva llamada Supabase (en ViewModel/Repository) |
|---|---|
| `generateReferralCode()` local | **Eliminar** — Supabase trigger `handle_new_user()` lo genera al registrarse |
| `load()` → `referralCode` del DataStore | `supabase.from("profiles").select().eq("user_id", auth.currentUser.id).single()` |
| `updateName/shift/startDate` → DataStore | `supabase.from("profiles").update({...}).eq("user_id", ...)` |
| `regenerateReferralCode()` | `supabase.from("profiles").update({referral_code: generate_referral_code()}).eq("user_id", ...)` *(requiere RPC o función SQL)* |
| Buscar amigo por código (`friendCode`) | `supabase.from("profiles").select().eq("referral_code", code.uppercase()).single()` |
| Enviar solicitud (`onSendRequest`) | `supabase.from("friendships").insert({requester_id: myProfileId, addressee_id: friendProfileId, status: "pending"})` |
| Ver solicitudes pendientes | `supabase.from("friendships").select().eq("addressee_id", myProfileId).eq("status", "pending")` |
| Aceptar/Rechazar solicitud | `supabase.from("friendships").update({status: "accepted"}).eq("id", friendshipId).eq("addressee_id", myProfileId)` |
| Ver amigos sincronizados (calendario) | `supabase.from("accepted_friends").select().eq("my_profile_id", myProfileId)` |

### 9.3 Flujo de migración sugerido (sin tocar código aún)

1. **Auth**: Integrar `SupabaseClient.client.gotrue` para login (Google/email)
2. **Repository**: Crear `ProfileRepository` y `FriendshipRepository` que usen `SupabaseClient.profiles` / `friendships`
3. **ViewModel**: `SettingsViewModel` deja de usar DataStore → usa Repositories
4. **FriendsTab**: `onSendRequest` llama a `FriendshipRepository.sendRequest(friendCode)`
5. **CalendarTab**: Leer de `accepted_friends` para mostrar turnos de amigos (colores Green/Blue según su `shift_pattern` + `start_date`)

### 9.4 Consideraciones de offline / caché

- Supabase-kt **no** tiene caché offline nativo
- Mantener DataStore como **caché local** (último perfil conocido, últimos amigos)
- Sincronizar en background: al abrir app → fetch Supabase → actualizar DataStore
- `referralCode` y `friendships` son de solo lectura en caché; writes van directo a Supabase