package com.civdevops.binancedemo.feature.auth

import android.content.ContextWrapper
import androidx.lifecycle.SavedStateHandle
import com.civdevops.binancedemo.core.testing.MainDispatcherRule
import com.civdevops.binancedemo.di.FakeGoogleSignIn
import com.civdevops.binancedemo.domain.auth.AuthError
import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.LoginOption
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.testing.FakeAuthRepository
import com.civdevops.binancedemo.testing.TestGraph
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Spec §11.1 Login: provider visibility by flags and build; validation; error mapping. */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val g = TestGraph()
    private val google = FakeGoogleSignIn()
    private val saved = SavedStateHandle()
    private val anyContext = ContextWrapper(null)

    private fun login(auth: FakeAuthRepository = g.auth) =
        LoginViewModel(g.session, g.accounts, google, saved, auth, g.config)

    private fun TestScope.settle() = runCurrent()

    @Test
    fun everyProviderIsShown_whenTheFlagsAreOn_andTheBuildHasFirebase() = runTest {
        val vm = login()
        settle()

        assertEquals(setOf(LoginOption.DEMO, LoginOption.EMAIL, LoginOption.GOOGLE), vm.state.value.options)
    }

    @Test
    fun aBuildWithoutFirebase_showsOnlyTheDemo() = runTest {
        val vm = login(FakeAuthRepository(available = false))
        settle()

        assertEquals(setOf(LoginOption.DEMO), vm.state.value.options)
    }

    @Test
    fun google_isHidden_withoutAWebClientId() = runTest {
        google.configured = false
        val vm = login()
        settle()

        assertEquals(setOf(LoginOption.DEMO, LoginOption.EMAIL), vm.state.value.options)
    }

    @Test
    fun theFlags_hideProviders_andAllOffStillShowsTheDemo() = runTest {
        val vm = login()
        g.config.update(AppConfig(allowEmailLogin = false))
        settle()
        assertEquals(setOf(LoginOption.DEMO, LoginOption.GOOGLE), vm.state.value.options)

        g.config.update(AppConfig(allowDemoUsers = false, allowEmailLogin = false, allowGoogleLogin = false))
        settle()
        assertEquals(setOf(LoginOption.DEMO), vm.state.value.options)
    }

    @Test
    fun theDemo_signsIn() = runTest {
        val vm = login()

        vm.startDemo()
        settle()

        assertEquals(ProfileType.DEMO, g.session.activeProfile.first()?.type)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun invalidInput_showsFieldErrors_andNeverCallsTheProvider() = runTest {
        val vm = login()
        vm.onEmailChange("not-an-email")
        vm.onPasswordChange("short")

        vm.submit()
        settle()

        assertEquals(AuthError.INVALID_EMAIL, vm.state.value.emailError)
        assertEquals(AuthError.WEAK_PASSWORD, vm.state.value.passwordError)
        assertTrue(g.auth.calls.isEmpty())
    }

    @Test
    fun editingAField_clearsItsError() = runTest {
        val vm = login()
        vm.submit()
        settle()
        assertEquals(AuthError.INVALID_EMAIL, vm.state.value.emailError)

        vm.onEmailChange("a@b.co")
        assertNull(vm.state.value.emailError)
        assertEquals(AuthError.WEAK_PASSWORD, vm.state.value.passwordError)
        vm.onPasswordChange("x")
        assertNull(vm.state.value.passwordError)
    }

    @Test
    fun signIn_opensTheAccount_andClearsThePassword() = runTest {
        val user = g.auth.addAccount("alice@example.com", "password1")
        val vm = login()
        vm.onEmailChange("alice@example.com")
        vm.onPasswordChange("password1")

        vm.submit()
        settle()

        assertEquals(user.uid, g.session.activeProfile.first()?.id)
        assertEquals("", vm.state.value.password)
        assertNull(vm.state.value.error)
    }

    @Test
    fun providerErrors_areShown() = runTest {
        g.auth.addAccount("alice@example.com", "password1")
        val vm = login()
        vm.onEmailChange("alice@example.com")
        vm.onPasswordChange("wrong-password")

        vm.submit()
        settle()
        assertEquals(AuthError.INVALID_CREDENTIALS, vm.state.value.error)

        g.auth.failNext = AuthError.NETWORK
        vm.submit()
        settle()
        assertEquals(AuthError.NETWORK, vm.state.value.error)
        assertNull(g.session.activeProfile.first())
    }

    @Test
    fun signUpMode_createsTheAccount() = runTest {
        val vm = login()
        vm.toggleMode()
        assertEquals(EmailMode.SIGN_UP, vm.state.value.mode)
        vm.onEmailChange("new@example.com")
        vm.onPasswordChange("password1")

        vm.submit()
        settle()

        assertEquals(ProfileType.EMAIL, g.session.activeProfile.first()?.type)
        assertEquals(1, g.auth.verificationEmails)
    }

    @Test
    fun signUp_withAnEmailInUse_showsTheError() = runTest {
        g.auth.addAccount("taken@example.com", "password1")
        val vm = login()
        vm.toggleMode()
        vm.onEmailChange("taken@example.com")
        vm.onPasswordChange("password2")

        vm.submit()
        settle()

        assertEquals(AuthError.EMAIL_IN_USE, vm.state.value.error)
    }

    @Test
    fun forgotPassword_needsAValidEmail_thenConfirmsTheSend() = runTest {
        val vm = login()
        vm.resetPassword()
        settle()
        assertEquals(AuthError.INVALID_EMAIL, vm.state.value.emailError)
        assertTrue(g.auth.calls.isEmpty())

        vm.onEmailChange("alice@example.com")
        vm.resetPassword()
        settle()
        assertEquals(LoginNotice.RESET_EMAIL_SENT, vm.state.value.notice)
        assertEquals(listOf("alice@example.com"), g.auth.resetEmails)
    }

    @Test
    fun google_signsInWithTheToken() = runTest {
        val vm = login()

        vm.signInWithGoogle(anyContext)
        settle()

        assertEquals(ProfileType.GOOGLE, g.session.activeProfile.first()?.type)
    }

    @Test
    fun google_aCancelledPicker_isNotAnError_butNoAccountIs() = runTest {
        val vm = login()
        google.result = GoogleTokenResult.Failed(AuthError.CANCELLED)
        vm.signInWithGoogle(anyContext)
        settle()
        assertNull(vm.state.value.error)

        google.result = GoogleTokenResult.Failed(AuthError.NO_CREDENTIALS)
        vm.signInWithGoogle(anyContext)
        settle()
        assertEquals(AuthError.NO_CREDENTIALS, vm.state.value.error)
        assertNull(g.session.activeProfile.first())
    }

    @Test
    fun theEmail_survivesProcessDeath_butThePasswordDoesNot() = runTest {
        val vm = login()
        vm.onEmailChange("alice@example.com")
        vm.onPasswordChange("password1")

        val restored = login()
        settle()

        assertEquals("alice@example.com", restored.state.value.email)
        assertEquals("", restored.state.value.password)
    }

    @Test
    fun otherActions_areIgnored_whileOneIsRunning() = runTest {
        g.auth.addAccount("alice@example.com", "password1")
        val picker = CompletableDeferred<Unit>()
        google.gate = picker
        val vm = login()
        vm.onEmailChange("alice@example.com")
        vm.onPasswordChange("password1")

        vm.signInWithGoogle(anyContext)
        assertTrue(vm.state.value.busy)
        vm.submit()
        vm.startDemo()
        vm.signInWithGoogle(anyContext)
        picker.complete(Unit)
        settle()

        assertEquals(1, google.requests)
        assertEquals(listOf("signInWithGoogle"), g.auth.calls)
        assertEquals(ProfileType.GOOGLE, g.session.activeProfile.first()?.type)
        assertFalse(vm.state.value.busy)
    }
}
