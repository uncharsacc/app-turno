package cl.miturno.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.datepicker.MaterialPickerOnPositiveButtonClickListener
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.format.TextStyle
import java.util.Locale

private val Green = Color(0xFF167447)
private val Blue = Color(0xFF2563A6)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SupabaseClient.init(this)
        setContent { MiTurnoApp() }
    }
}

// ViewModel de autenticación
class AuthViewModel : androidx.lifecycle.ViewModel() {
    private val authRepo = AuthRepository()

    var isLoading by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var isAuthenticated by mutableStateOf(false)
        private set

    init { checkSession() }

    private fun checkSession() = viewModelScope.launch {
        // Verificar si hay tokens persistidos en SupabaseClient (cargados por init en onCreate)
        isAuthenticated = SupabaseClient.currentUserId != null && !SupabaseClient.accessToken.isNullOrBlank()
    }

    fun signInWithEmail(email: String, password: String) = viewModelScope.launch {
        isLoading = true
        errorMessage = null
        val success = authRepo.signInWithEmail(email, password)
        isAuthenticated = success
        if (!success) errorMessage = "Credenciales inválidas"
        isLoading = false
    }

    fun signUpWithEmail(context: Context, email: String, password: String, fullName: String, inviteCode: String) = viewModelScope.launch {
        isLoading = true
        errorMessage = null

        // Validar código de invitación
        val normalizedCode = inviteCode.trim().uppercase()
        val profileRepo = ProfileRepository()
        val friendProfile = profileRepo.findProfileByReferralCode(normalizedCode)

        if (friendProfile == null) {
            errorMessage = "Código de invitación inválido. Pide un código válido a un amigo."
            isLoading = false
            return@launch
        }

        // Guardar inviteCode en SharedPreferences para procesar después del login
        val prefs = context.getSharedPreferences("mi_turno_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("pending_invite_code", normalizedCode).apply()

        val success = authRepo.signUpWithEmail(email, password, fullName)
        isAuthenticated = success
        if (!success) {
            errorMessage = "Error al registrar (¿email ya existe?)"
        }
        isLoading = false
    }

    fun signOut() = viewModelScope.launch {
        authRepo.signOut()
        isAuthenticated = false
    }
}

@Composable
fun provideAuthViewModel(content: @Composable (AuthViewModel) -> Unit) {
    val viewModel = viewModel<AuthViewModel>()
    content(viewModel)
}

// ViewModel que usa Supabase
class SettingsViewModel : androidx.lifecycle.ViewModel() {
    private val profileRepo = ProfileRepository()
    private val friendshipRepo = FriendshipRepository()

    // Estado observado por la UI
    var shift by mutableStateOf("9x3")
        private set
    var startDate by mutableStateOf<LocalDate>(LocalDate.now())
        private set
    var name by mutableStateOf("")
        private set
    var nickname by mutableStateOf("")
        private set
    var showNicknameToFriends by mutableStateOf(true)
        private set
    var referralCode by mutableStateOf("")
        private set
    var isLoading by mutableStateOf(true)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var pendingRequests by mutableStateOf<List<Friendship>>(emptyList())
        private set
    var sentRequests by mutableStateOf<List<Friendship>>(emptyList())
        private set
    var acceptedFriends by mutableStateOf<List<AcceptedFriend>>(emptyList())
        private set

    internal fun loadProfile(context: Context) = viewModelScope.launch {
        isLoading = true
        errorMessage = null
        try {
            val profile = profileRepo.ensureCurrentProfile()
            if (profile != null) {
                shift = profile.shift_pattern
                startDate = LocalDate.parse(profile.start_date)
                name = profile.name
                nickname = profile.nickname
                showNicknameToFriends = profile.show_nickname_to_friends
                referralCode = profile.referral_code
            }

            // Procesar código de invitación pendiente si existe
            val prefs = context.getSharedPreferences("mi_turno_prefs", Context.MODE_PRIVATE)
            val pendingCode = prefs.getString("pending_invite_code", null)
            if (pendingCode != null && !pendingCode.isBlank()) {
                prefs.edit().remove("pending_invite_code").apply()
                sendFriendRequest(pendingCode)
            }

            loadFriendships()
        } catch (e: Exception) {
            errorMessage = "Error cargando perfil: ${e.message}"
        } finally {
            isLoading = false
        }
    }

    private fun loadFriendships() = viewModelScope.launch {
        try {
            pendingRequests = friendshipRepo.getPendingRequests()
            sentRequests = friendshipRepo.getSentRequests()
            acceptedFriends = friendshipRepo.getAcceptedFriends()
        } catch (e: Exception) {
            errorMessage = "Error cargando amigos: ${e.message}"
        }
    }

    fun updateShift(newShift: String) = viewModelScope.launch {
        shift = newShift
        val updated = profileRepo.updateProfile(shiftPattern = newShift)
        updated?.let { p -> shift = p.shift_pattern; showSnackbar("Turno actualizado") }
    }

    fun updateStartDate(newDate: LocalDate) = viewModelScope.launch {
        startDate = newDate
        val updated = profileRepo.updateProfile(startDate = newDate)
        updated?.let { p -> startDate = LocalDate.parse(p.start_date); showSnackbar("Fecha guardada") }
    }

    fun updateName(newName: String) = viewModelScope.launch {
        name = newName
        val updated = profileRepo.updateProfile(name = newName)
        updated?.let { p -> name = p.name }
    }

    fun updateNickname(newNickname: String) = viewModelScope.launch {
        nickname = newNickname
        val updated = profileRepo.updateProfile(nickname = newNickname)
        updated?.let { p -> nickname = p.nickname; showSnackbar("Apodo guardado") }
    }

    fun updateShowNicknameToFriends(newValue: Boolean) = viewModelScope.launch {
        showNicknameToFriends = newValue
        val updated = profileRepo.updateProfile(showNicknameToFriends = newValue)
        updated?.let { p -> showNicknameToFriends = p.show_nickname_to_friends }
    }

    private fun showSnackbar(msg: String) {
        // The snackbar will be shown via LaunchedEffect in MiTurnoApp observing errorMessage
        errorMessage = msg
    }

    fun regenerateReferralCode() = viewModelScope.launch {
        val updated = profileRepo.regenerateReferralCode()
        updated?.let { referralCode = it.referral_code }
        loadFriendships()
    }

    fun sendFriendRequest(friendCode: String) = viewModelScope.launch {
        val normalizedCode = friendCode.trim().uppercase()

        // Código maestro PRUEBA01: agregar amigo simulado en memoria sin llamar a Supabase
        if (normalizedCode == "PRUEBA01") {
            val testFriend = AcceptedFriend(
                friendship_id = "prueba-01",
                my_profile_id = SupabaseClient.currentUserId ?: "",
                friend_profile_id = "00000000-0000-0000-0000-000000000000",
                friend_name = "Usuario Prueba",
                friend_shift = "9x3",
                friend_start_date = LocalDate.now().toString(),
                friend_referral_code = "PRUEBA01"
            )
            acceptedFriends = acceptedFriends + testFriend
            errorMessage = "Amigo de prueba PRUEBA01 agregado"
            return@launch
        }

        try {
            val friendProfile = profileRepo.findProfileByReferralCode(normalizedCode)
            friendProfile?.let { profile ->
                friendshipRepo.sendRequest(profile.id)
                loadFriendships()
            } ?: run {
                errorMessage = "Código de referido no encontrado"
            }
        } catch (e: Exception) {
            errorMessage = "Error al enviar solicitud: ${e.message}"
        }
    }

    fun acceptRequest(friendshipId: String) = viewModelScope.launch {
        friendshipRepo.acceptRequest(friendshipId)
        loadFriendships()
    }

    fun declineRequest(friendshipId: String) = viewModelScope.launch {
        friendshipRepo.declineRequest(friendshipId)
        loadFriendships()
    }

    fun refresh(context: Context) {
        loadProfile(context)
    }
}

@Composable
fun provideViewModel(content: @Composable (SettingsViewModel) -> Unit) {
    val viewModel = viewModel<SettingsViewModel>()
    content(viewModel)
}

// Pantalla de autenticación
@Composable
fun AuthScreen(authVm: AuthViewModel, onAuthenticated: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var isSignUp by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    var confirmPasswordVisible by remember { mutableStateOf(false) }
    val context = LocalContext.current

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("MI TURNO", style = MaterialTheme.typography.labelLarge, color = Green, fontWeight = FontWeight.Bold)
        Text("Tu trabajo, tus descansos.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(32.dp))

        if (authVm.isLoading) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text("Cargando...")
        } else {
            authVm.errorMessage?.let { msg ->
                Text(msg, color = Color.Red, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
            }

            if (isSignUp) {
                OutlinedTextField(value = firstName, onValueChange = { firstName = it },
                    label = { Text("Nombre") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = lastName, onValueChange = { lastName = it },
                    label = { Text("Apellido") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = inviteCode, onValueChange = { inviteCode = it },
                    label = { Text("Código de invitación / amigo *") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = VisualTransformation { text ->
                        TransformedText(AnnotatedString(text.text.uppercase()), object : OffsetMapping {
                            override fun originalToTransformed(offset: Int): Int = offset
                            override fun transformedToOriginal(offset: Int): Int = offset
                        })
                    })
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = email, onValueChange = { email = it },
                    label = { Text("Email") }, modifier = Modifier.fillMaxWidth(),
                    singleLine = true)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Contraseña") },
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (passwordVisible) "Ocultar contraseña" else "Mostrar contraseña"
                            )
                        }
                    }
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it },
                    label = { Text("Confirmar contraseña") },
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (confirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { confirmPasswordVisible = !confirmPasswordVisible }) {
                            Icon(
                                imageVector = if (confirmPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (confirmPasswordVisible) "Ocultar contraseña" else "Mostrar contraseña"
                            )
                        }
                    }
                )
                if (confirmPassword.isNotBlank() && password != confirmPassword) {
                    Text("Las contraseñas no coinciden", color = Color.Red, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(16.dp))
                val passwordsMatch = password == confirmPassword && password.length >= 6
                val formValid = firstName.isNotBlank() && lastName.isNotBlank() && inviteCode.isNotBlank() && email.isNotBlank() && passwordsMatch
                Button(onClick = {
                    val fullName = "$firstName $lastName".trim()
                    authVm.signUpWithEmail(context, email, password, fullName, inviteCode)
                }, modifier = Modifier.fillMaxWidth(), enabled = formValid) {
                    Text("Registrarse")
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { isSignUp = false; confirmPassword = ""; firstName = ""; lastName = ""; inviteCode = "" }) {
                    Text("¿Ya tienes cuenta? Iniciar sesión")
                }
            } else {
                OutlinedTextField(value = email, onValueChange = { email = it },
                    label = { Text("Email") }, modifier = Modifier.fillMaxWidth(),
                    singleLine = true)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Contraseña") },
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (passwordVisible) "Ocultar contraseña" else "Mostrar contraseña"
                            )
                        }
                    }
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = { authVm.signInWithEmail(email, password) }, modifier = Modifier.fillMaxWidth(), enabled = email.isNotBlank() && password.isNotBlank()) {
                    Text("Iniciar sesión")
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { isSignUp = true; confirmPassword = "" }) {
                    Text("¿No tienes cuenta? Regístrate")
                }
            }
        }
    }
}

@Composable
fun MiTurnoApp() {
    val context = LocalContext.current
    provideAuthViewModel { authVm ->
        if (!authVm.isAuthenticated) {
            AuthScreen(authVm, { })
        } else {
            provideViewModel { vm ->
                var tab by remember { mutableStateOf(0) }
                val now = LocalDate.now()
                var month by remember { mutableStateOf(YearMonth.from(now)) }
                var friendCode by remember { mutableStateOf("") }
                var showPendingDialog by remember { mutableStateOf(false) }

                // Cargar perfil con contexto para procesar inviteCode pendiente
                LaunchedEffect(Unit) {
                    vm.loadProfile(context)
                }

                // Valores del ViewModel
                val shift = vm.shift
                val start = vm.startDate
                val name = vm.name
                val referralCode = vm.referralCode
                val isLoading = vm.isLoading
                val errorMessage = vm.errorMessage
                val pendingRequests = vm.pendingRequests
                val acceptedFriends = vm.acceptedFriends

                val workDays = shift.substringBefore("x").toIntOrNull() ?: 9
                val restDays = shift.substringAfter("x").toIntOrNull() ?: 3
                val cycle = workDays + restDays
                val today = LocalDate.now()
                val todayOffset = ChronoUnit.DAYS.between(start, today)
                val phase = if (todayOffset < 0) -1 else Math.floorMod(todayOffset.toLong(), cycle.toLong()).toInt()
                val isWorking = phase in 0 until workDays
                val nextChange = if (todayOffset < 0) start else today.plusDays(
                    (if (isWorking) workDays - phase else cycle - phase).toLong()
                )

                val snackbarHostState = remember { SnackbarHostState() }
                MaterialTheme(colorScheme = lightColorScheme(primary = Green, secondary = Blue)) {
                    Scaffold(
                        bottomBar = {
                            NavigationBar {
                                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 },
                                    icon = { Icon(Icons.Default.CalendarMonth, null) }, label = { Text("Calendario") })
                                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 },
                                    icon = { Icon(Icons.Default.People, null) }, label = { Text("Amigos") })
                                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 },
                                    icon = { Icon(Icons.Default.Person, null) }, label = { Text("Mi perfil") })
                            }
                        },
                        snackbarHost = { SnackbarHost(snackbarHostState) }
                    ) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding).padding(18.dp)) {
                            if (isLoading) {
                                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(16.dp))
                                    Text("Cargando...")
                                }
                            } else {
                                errorMessage?.let { msg ->
                                    LaunchedEffect(msg) {
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                }

                                Text("MI TURNO", style = MaterialTheme.typography.labelLarge, color = Green, fontWeight = FontWeight.Bold)
                                Text("Tu trabajo, tus descansos.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(16.dp))

                                when (tab) {
                                    0 -> CalendarTab(
                                        shift = shift, start = start, workDays = workDays, restDays = restDays,
                                        cycle = cycle, todayOffset = todayOffset.toLong(), phase = phase, isWorking = isWorking,
                                        nextChange = nextChange, month = month, onMonthChange = { month = it },
                                        acceptedFriends = acceptedFriends
                                    )
                                    1 -> FriendsTab(
                                        referralCode = referralCode,
                                        acceptedFriends = acceptedFriends,
                                        onShareCode = {
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, "Únete a Mi Turno con mi código: $referralCode")
                                            }
                                            context.startActivity(Intent.createChooser(shareIntent, "Compartir código"))
                                        },
                                        onRemoveFriend = { friendshipId ->
                                            // TODO: implement remove friend
                                        }
                                    )
                                    else -> ProfileTab(
                                        settingsVm = vm,
                                        isLoading = isLoading,
                                        authVm = authVm
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CalendarTab(
    shift: String, start: LocalDate, workDays: Int, restDays: Int,
    cycle: Int, todayOffset: Long, phase: Int, isWorking: Boolean, nextChange: LocalDate,
    month: YearMonth, onMonthChange: (YearMonth) -> Unit,
    acceptedFriends: List<AcceptedFriend>
) {
    val today = LocalDate.now()
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF1F7F3))) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("TU TURNO", color = Color.Gray)
            Text(shift, style = MaterialTheme.typography.headlineLarge, color = Green, fontWeight = FontWeight.Bold)
            Text("$workDays días de trabajo · $restDays días de descanso")
            Spacer(Modifier.height(12.dp))
            Text(if (todayOffset < 0) "Tu ciclo aún no comienza" else if (isWorking) "ESTÁS TRABAJANDO" else "ESTÁS DESCANSANDO",
                color = if (isWorking) Green else Blue, fontWeight = FontWeight.Bold)
            Text(if (todayOffset < 0) "Inicio: $start" else "Próximo cambio: $nextChange")
        }
    }
    Spacer(Modifier.height(16.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        // Usar java.time para nombre del mes
        val monthName = month.month.getDisplayName(TextStyle.FULL, Locale("es", "CL")).replaceFirstChar { it.uppercase() }
        Text("$monthName ${month.year}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row {
            TextButton(onClick = { onMonthChange(month.minusMonths(1)) }) { Text("‹") }
            TextButton(onClick = { onMonthChange(month.plusMonths(1)) }) { Text("›") }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("L","M","M","J","V","S","D").forEach { Text(it, modifier = Modifier.weight(1f), color = Color.Gray) }
    }
    val first = month.atDay(1)
    // java.time: DayOfWeek.MONDAY = 1 ... SUNDAY = 7, ajustar a 0-6 (L=0)
    val leading = first.dayOfWeek.value - 1
    val cells: List<LocalDate?> = List(leading) { null } +
        (1..month.lengthOfMonth()).map { month.atDay(it) }
    LazyVerticalGrid(columns = GridCells.Fixed(7), modifier = Modifier.fillMaxSize()) {
        items(cells) { date ->
            val isToday = date != null && date == today
            val (bgColor, textColor) = when {
                date == null -> Color.Transparent to Color.White
                date.compareTo(start) < 0 -> Color(0xFFF1F1F1) to Color.Gray
                else -> {
                    val n = ChronoUnit.DAYS.between(start, date!!)
                    val isWork = Math.floorMod(n.toLong(), cycle.toLong()) < workDays
                    (if (isWork) Green else Blue) to Color.White
                }
            }
            // Verificar si algún amigo está trabajando/descansando ese día
            val friendColors = if (date == null) {
                emptyList<Color>()
            } else {
                acceptedFriends.mapNotNull { friend ->
                    val fWorkDays = friend.friendWorkDays()
                    val fRestDays = friend.friendRestDays()
                    val fCycle = fWorkDays + fRestDays
                    val fStart = friend.friendStartDate()
                    val fOffset = ChronoUnit.DAYS.between(fStart, date!!)
                    if (fOffset >= 0) {
                        val fPhase = Math.floorMod(fOffset.toLong(), fCycle.toLong()).toInt()
                        if (fPhase < fWorkDays) Green else Blue
                    } else null
                }
            }
            val gold = Color(0xFFFFD600)
            Box(
                Modifier.padding(3.dp).aspectRatio(1f)
                    .background(
                        if (friendColors.isNotEmpty()) Color.White else bgColor,
                        RoundedCornerShape(10.dp)
                    )
                    .padding(if (friendColors.isNotEmpty()) 1.dp else 0.dp)
                    .background(bgColor, RoundedCornerShape(9.dp))
                    .border(if (isToday) BorderStroke(2.5.dp, gold) else BorderStroke(0.dp, Color.Transparent), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (date != null) Text("${date.dayOfMonth}",
                    color = textColor, fontWeight = if (isToday) FontWeight.ExtraBold else FontWeight.SemiBold)
                // Indicadores de amigos (pequeños puntos)
                if (friendColors.isNotEmpty()) {
                    Row(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        friendColors.take(3).forEach { color ->
                            Box(Modifier.size(4.dp).background(color, RoundedCornerShape(2.dp)))
                        }
                        if (friendColors.size > 3) {
                            Text("+${friendColors.size - 3}", fontSize = 6.sp, color = Color.White)
                        }
                    }
                }
                // Indicador día de hoy - pequeño punto dorado
                if (isToday) {
                    Box(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(Modifier.size(6.dp).background(gold, RoundedCornerShape(3.dp)))
                    }
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(Green, RoundedCornerShape(3.dp)))
        Text(" Trabajo", modifier = Modifier.padding(end = 12.dp))
        Box(Modifier.size(10.dp).background(Blue, RoundedCornerShape(3.dp)))
        Text(" Descanso")
        if (acceptedFriends.isNotEmpty()) {
            Spacer(Modifier.width(16.dp))
            Text("· Amigos: puntos de color", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        }
    }
}

@Composable
fun FriendsTab(
    referralCode: String,
    acceptedFriends: List<AcceptedFriend>,
    onShareCode: () -> Unit,
    onRemoveFriend: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    val friendshipRepo = remember { FriendshipRepository() }
    val scope = rememberCoroutineScope()

    // Fetch friend profiles to get nickname and show_nickname_to_friends
    val friendProfiles by remember { mutableStateOf(mutableMapOf<String, Profile>()) }

    LaunchedEffect(acceptedFriends) {
        acceptedFriends.forEach { friend ->
            if (!friendProfiles.contains(friend.friend_profile_id)) {
                scope.launch {
                    val profile = friendshipRepo.getFriendProfile(friend.friend_profile_id)
                    profile?.let {
                        friendProfiles[friend.friend_profile_id] = it
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text("MIS AMIGOS", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))

        // Tu código de invitación - tarjeta destacada
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9)), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("TU CÓDIGO DE INVITACIÓN", color = Color.Gray, fontWeight = FontWeight.Bold)
                Text(referralCode, style = MaterialTheme.typography.headlineLarge, color = Green, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                Text("Compártelo para invitar a más compañeros", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        clipboardManager.setPrimaryClip(ClipData.newPlainText("Referral Code", referralCode))
                    }) {
                        Text("Copiar código")
                    }
                    Button(onClick = onShareCode, colors = ButtonDefaults.buttonColors(containerColor = Blue)) {
                        Text("Compartir con amigos")
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Text("MIS AMIGOS CONECTADOS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

        if (acceptedFriends.isEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF5F5F5)), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Aún no tienes amigos conectados", style = MaterialTheme.typography.bodyLarge, color = Color.Gray)
                    Text("Cuando un amigo use tu código al registrarse, aparecerá aquí automáticamente.", style = MaterialTheme.typography.bodyMedium, color = Color.Gray)
                }
            }
        } else {
            acceptedFriends.forEach { friend ->
                val friendProfile = friendProfiles[friend.friend_profile_id]
                val displayName = friendProfile?.let { profile ->
                    if (profile.show_nickname_to_friends && profile.nickname.isNotBlank()) {
                        profile.nickname
                    } else {
                        friend.friend_name
                    }
                } ?: friend.friend_name

                Card(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(if (displayName.isNotBlank()) displayName else "Amigo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("Turno: ${friend.friend_shift} · Inicio: ${friend.friend_start_date}", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                            // Mostrar indicador si se muestra el apodo
                            if (friendProfile?.show_nickname_to_friends == true && friendProfile?.nickname?.isNotBlank() == true) {
                                Text("Apodo: ${friendProfile.nickname}", style = MaterialTheme.typography.bodySmall, color = Green)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { /* TODO: ver calendario del amigo */ }, colors = ButtonDefaults.buttonColors(containerColor = Blue)) {
                                Text("Ver calendario")
                            }
                            OutlinedButton(onClick = { onRemoveFriend(friend.friendship_id) }) {
                                Text("Quitar")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileTab(
    settingsVm: SettingsViewModel,
    isLoading: Boolean,
    authVm: AuthViewModel
) {
    val context = LocalContext.current
    val clipboardManager = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    var showDatePicker by remember { mutableStateOf(false) }
    var isEditingNickname by remember { mutableStateOf(false) }
    // Estado local para el texto mientras se edita (evita salto del cursor)
    var draftNickname by remember(isEditingNickname) { mutableStateOf(settingsVm.nickname) }
    val snackbarHostState = remember { SnackbarHostState() }

    // Observar cambios en errorMessage para mostrar snackbar
    LaunchedEffect(settingsVm.errorMessage) {
        settingsVm.errorMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Sincronizar draftNickname cuando cambie isEditingNickname o settingsVm.nickname
    LaunchedEffect(Unit, isEditingNickname) {
        if (isEditingNickname) {
            draftNickname = settingsVm.nickname
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text("MI PERFIL", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        // Nombre y Apellido registrado (solo lectura)
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF5F5F5)), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("NOMBRE REGISTRADO", color = Color.Gray, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                Text(settingsVm.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Green)
            }
        }

        Spacer(Modifier.height(12.dp))

        // Apodo - modo compacto vs edición
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF5F5F5)), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Apodo (opcional)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (!isEditingNickname) {
                        IconButton(onClick = { isEditingNickname = true }) {
                            Icon(Icons.Default.Edit, contentDescription = "Editar apodo", tint = Green)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                if (isEditingNickname) {
                    // Modo edición
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = draftNickname,
                            onValueChange = { newValue: String -> draftNickname = newValue },
                            label = { Text("Apodo") },
                            modifier = Modifier.weight(1f),
                            enabled = !isLoading,
                            singleLine = true
                        )
                        Button(
                            onClick = {
                                settingsVm.updateNickname(draftNickname.trim())
                                isEditingNickname = false
                            },
                            enabled = !isLoading,
                            colors = ButtonDefaults.buttonColors(containerColor = Green)
                        ) {
                            Text("Guardar")
                        }
                    }
                } else {
                    // Modo compacto - solo lectura
                    Text(
                        if (settingsVm.nickname.isNotBlank()) settingsVm.nickname else "Sin apodo",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (settingsVm.nickname.isNotBlank()) Color.Black else Color.Gray,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(Modifier.height(12.dp))

                // Switch: Mostrar mi apodo a mis amigos
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Mostrar mi apodo a mis amigos", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settingsVm.showNicknameToFriends,
                        onCheckedChange = { newValue ->
                            settingsVm.updateShowNicknameToFriends(newValue)
                        },
                        enabled = !isLoading
                    )
                }
                if (settingsVm.showNicknameToFriends) {
                    Text(
                        "Tus amigos verán: ${if (settingsVm.nickname.isNotBlank()) settingsVm.nickname else "tu nombre real"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                } else {
                    Text(
                        "Tus amigos verán: tu nombre real",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("Selecciona tu ciclo de trabajo")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("8x5", "9x3", "8x4", "10x5", "12x4", "14x7").forEach { option ->
                FilterChip(selected = settingsVm.shift == option, onClick = { settingsVm.updateShift(option) }, label = { Text(option) }, enabled = !isLoading)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Fecha de inicio del primer día trabajado")

        OutlinedButton(onClick = { showDatePicker = true }, modifier = Modifier.fillMaxWidth(), enabled = !isLoading) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Fecha de inicio")
                Text(settingsVm.startDate.toString(), color = Green, fontWeight = FontWeight.Bold)
            }
        }

        if (showDatePicker) {
            val initialMillis = remember(settingsVm.startDate) {
                settingsVm.startDate.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            }
            val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
            DatePickerDialog(
                onDismissRequest = { showDatePicker = false },
                confirmButton = {
                    TextButton(onClick = {
                        datePickerState.selectedDateMillis?.let { millis ->
                            val pickedDate = java.time.Instant.ofEpochMilli(millis)
                                .atZone(java.time.ZoneOffset.UTC)
                                .toLocalDate()
                            settingsVm.updateStartDate(pickedDate)
                        }
                        showDatePicker = false
                    }) {
                        Text("Aceptar")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDatePicker = false }) {
                        Text("Cancelar")
                    }
                }
            ) {
                DatePicker(state = datePickerState)
            }
        }

        Text("Selecciona el primer día que trabajaste. Ej: si empezaste hace 4 días, elige esa fecha.",
            style = MaterialTheme.typography.bodySmall, color = Color.Gray)

        Spacer(Modifier.height(16.dp))
        Divider()
        Spacer(Modifier.height(12.dp))

        Text("CÓDIGO DE REFERIDO", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("Tu código único: ${settingsVm.referralCode}", style = MaterialTheme.typography.bodyLarge, color = Green, fontWeight = FontWeight.Bold)
        Text("Comparte este código para que tus amigos te agreguen y vean tu turno.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                clipboardManager.setPrimaryClip(ClipData.newPlainText("Referral Code", settingsVm.referralCode))
            }, enabled = !isLoading) {
                Text("Copiar")
            }
            OutlinedButton(onClick = { settingsVm.regenerateReferralCode() }, enabled = !isLoading) {
                Text("Regenerar")
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Nota: Al regenerar, tu código anterior dejará de funcionar para nuevos amigos.",
            style = MaterialTheme.typography.bodySmall, color = Color.Gray)

        Spacer(Modifier.height(16.dp))
        Button(onClick = { authVm.signOut() }, colors = ButtonDefaults.buttonColors(containerColor = Color.Gray)) {
            Text("Cerrar sesión")
        }

        SnackbarHost(hostState = snackbarHostState)
    }
}