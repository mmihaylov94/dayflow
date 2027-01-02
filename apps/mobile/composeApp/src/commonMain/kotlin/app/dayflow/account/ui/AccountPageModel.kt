package app.dayflow.account.ui

import app.dayflow.account.AccountAlert
import app.dayflow.account.AccountController
import app.dayflow.account.AccountForm
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountProgress
import app.dayflow.account.AccountStatus
import app.dayflow.account.DeletionWay
import app.dayflow.account.SignInMethod
import app.dayflow.account.UnfinishedWork
import app.dayflow.account.WaitingChanges
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupViewModel
import app.dayflow.planner.TaskDateFormat
import app.dayflow.sync.ui.SavingProblem
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** One button, row or text link: what it says and does. A row may have a [detail] under its label. */
internal class PageAction(
    val label: String,
    val isEnabled: Boolean = true,
    val style: Style = Style.PLAIN,
    val detail: String? = null,
    val onClick: () -> Unit,
) {
    /** [GOOGLE] is Google's own button, whatever the page's others look like (D-230). */
    enum class Style { PLAIN, PRIMARY, DANGER, GOOGLE }

    /** It waits for what runs, which a [Style.GOOGLE] button shows in another way than that it cannot be used. */
    var isBusy: Boolean = false
        private set

    fun busy(isBusy: Boolean): PageAction = also { it.isBusy = isBusy }

    /** How a test finds the button. */
    var tag: String? = null
        private set

    fun tagged(tag: String): PageAction = also { it.tag = tag }
}

/** One part of a page of the signed-in account, from top to bottom. */
internal sealed interface PageBlock {
    class Heading(val text: String) : PageBlock
    class Body(val text: String) : PageBlock

    /** What is only to be read, in the place of a row that opens something. */
    class Fact(val label: String, val value: String) : PageBlock
    class Bullets(val lines: List<String>) : PageBlock
    class Section(val title: String, val text: String, val action: PageAction? = null) : PageBlock

    /** Rows that open another page. */
    class Rows(val rows: List<PageAction>) : PageBlock
    data object NameField : PageBlock
    data object PasswordField : PageBlock

    /** Below the [PasswordField], which then asks for the current one. */
    data object NewPasswordField : PageBlock
    data object CodeField : PageBlock

    /** Text links next to each other. */
    class Links(val links: List<PageAction>) : PageBlock

    /** "Before you delete". [lost]: the counts of what would be lost, when there is any. [export]: how the last export went. */
    class BeforeDeletion(
        val text: String?,
        val lost: WaitingChanges?,
        val isSaving: Boolean,
        val problem: String?,
        val actions: List<PageAction>,
        val export: BackupPhase?,
    ) : PageBlock
}

/**
 * The app's one export, as the account pages offer it. [phase] says how it went; [onExport] opens the system's save screen,
 * and [onCancel] ends a running export at once.
 */
internal class BackupExport(
    val phase: BackupPhase,
    private val canStart: Boolean,
    isSlow: Boolean = false,
    private val onCancel: (() -> Unit)? = null,
    private val onExport: () -> Unit,
) {
    /** It still reads the data that would be removed. */
    val isRunning: Boolean = phase == BackupPhase.Exporting

    /** Its result comes before anything else, also before leaving. One that may never end holds nobody. */
    val mustWait: Boolean = isRunning && !isSlow

    /** The button that ends the running export; null without one. */
    val cancel: PageAction? = onCancel?.takeIf { isRunning }?.let { PageAction(AccountText.CANCEL_EXPORT, onClick = it) }

    /** The one button of the export: its start, or its end while it runs. */
    fun action(isFree: Boolean = true): PageAction = cancel ?: PageAction(AccountText.EXPORT_BACKUP, isFree && canStart, onClick = onExport)
}

/** The export of [backup], also one that was started and left elsewhere. */
internal fun exportOf(backup: BackupViewModel) = backup.exportRun.let { run ->
    BackupExport(run.phase, backup.uiState.canExport && run.phase != BackupPhase.Exporting, run.isSlow, backup::cancelExport, backup::export)
}

/** How the pages write the time of a deletion, on the device's clock. */
internal class DeletionDates(private val format: TaskDateFormat, private val is24Hour: Boolean, private val zone: TimeZone) {
    /** The server's word. */
    fun exact(at: Instant): String {
        val local = at.toLocalDateTime(zone)
        return AccountText.deletedOn(format.fullDate(local.date), format.time(local.time, is24Hour))
    }

    /** This device's own estimate, so without a time. */
    fun estimated(at: Instant): String = AccountText.deletedAround(format.fullDate(at.toLocalDateTime(zone).date))
}

/**
 * What the pages of the signed-in account show for the state of [accounts], and the offer to cancel a deletion (V3-16):
 * everything but its looks. [savingProblem] is what keeps the last changes from reaching the account. [askSignOutOthers] opens the question before the other devices are signed out.
 */
internal class AccountPageModel(
    private val accounts: AccountController,
    private val export: BackupExport?,
    private val savingProblem: SavingProblem?,
    private val dates: DeletionDates,
    private val askSignOutOthers: () -> Unit,
) {
    /** The email that the server last told; it may arrive while a page is open. */
    private fun email(form: AccountForm): String? =
        (accounts.uiState.status as? AccountStatus.SignedIn)?.email ?: form.email.ifEmpty { null }

    /** The parts of the open page, or null for the sign-in pages and for the last one, which have their own. */
    fun blocks(form: AccountForm): List<PageBlock>? {
        val email = email(form)
        val isIdle = form.progress == null
        return when (form.page) {
            AccountPage.WELCOME, AccountPage.REGISTER, AccountPage.CODE, AccountPage.SIGN_IN, AccountPage.FORGOT,
            AccountPage.NEW_PASSWORD, AccountPage.DELETED,
            -> null
            AccountPage.DELETION -> listOfNotNull(
                PageBlock.Heading(AccountText.DELETION_SCHEDULED),
                form.purgeAt?.let { PageBlock.Body(dates.exact(it)) },
                PageBlock.Body(AccountText.DELETION_CANCEL_BODY),
            )
            AccountPage.ACCOUNT -> settings(email)
            AccountPage.NAME -> listOf(PageBlock.NameField)
            AccountPage.METHODS -> methods(form, email, isIdle)
            AccountPage.ADD_GOOGLE -> listOf(PageBlock.Body(AccountText.addGoogleBody(email)), PageBlock.PasswordField)
            AccountPage.CHANGE_PASSWORD -> listOf(
                PageBlock.Body(AccountText.CHANGE_PASSWORD_BODY), PageBlock.PasswordField, PageBlock.NewPasswordField,
                PageBlock.Body(AccountText.CHANGE_PASSWORD_HELP),
            )
            AccountPage.DEVICES -> devices(form, email)
            AccountPage.DELETE -> deletion(form, email)
            AccountPage.DELETE_PROOF -> proof(form, email, isIdle)
        }
    }

    /** Profile settings (AC9). */
    private fun settings(email: String?): List<PageBlock> {
        val name = (accounts.uiState.status as? AccountStatus.SignedIn)?.name
        return listOf(
            PageBlock.Rows(listOf(opens(AccountPage.NAME, if (name == null) AccountText.ADD_NAME else AccountText.NAME_ROW, name))),
            PageBlock.Fact(AccountText.EMAIL, email ?: AccountText.EMAIL_UNKNOWN),
            PageBlock.Rows(
                listOf(
                    opens(AccountPage.METHODS, detail = AccountText.methods(accounts.uiState.signInMethod)),
                    opens(AccountPage.DEVICES),
                    opens(AccountPage.DELETE, style = PageAction.Style.DANGER),
                ),
            ),
        )
    }

    private fun opens(page: AccountPage, label: String = AccountText.title(page), detail: String? = null, style: PageAction.Style = PageAction.Style.PLAIN) =
        PageAction(label, style = style, detail = detail) { accounts.goTo(page) }

    private fun methods(form: AccountForm, email: String?, isIdle: Boolean): List<PageBlock> {
        val method = accounts.uiState.signInMethod
        val google = when {
            form.info == AccountInfo.GOOGLE_ADDED -> PageBlock.Section(AccountText.GOOGLE, AccountText.GOOGLE_IS_ADDED)
            method == SignInMethod.GOOGLE -> PageBlock.Section(AccountText.GOOGLE, AccountText.SIGNED_IN_WITH_GOOGLE)
            else -> PageBlock.Section(
                AccountText.GOOGLE, AccountText.googleCanBeAdded(email),
                PageAction(AccountText.title(AccountPage.ADD_GOOGLE), isIdle) { accounts.goTo(AccountPage.ADD_GOOGLE) },
            )
        }
        val change = if (!accounts.canChangePassword) null else {
            PageAction(AccountText.title(AccountPage.CHANGE_PASSWORD), isIdle) { accounts.goTo(AccountPage.CHANGE_PASSWORD) }
        }
        return listOf(google, PageBlock.Section(AccountText.EMAIL_AND_PASSWORD, AccountText.passwordMethod(method), change))
    }

    /** Nothing is said about the devices before they are counted. */
    private fun devices(form: AccountForm, email: String?): List<PageBlock> {
        val others = form.otherDevices ?: return emptyList()
        return listOf(
            PageBlock.Section(AccountText.THIS_DEVICE, AccountText.thisDevice(email)),
            PageBlock.Section(
                AccountText.OTHER_DEVICES, AccountText.otherDevices(others),
                if (others == 0) null else PageAction(AccountText.signOutOthers(others), form.canSend, onClick = askSignOutOthers),
            ),
        )
    }

    private fun deletion(form: AccountForm, email: String?): List<PageBlock> {
        val waiting = form.waiting
        // Until it is known what happens to the tasks on this device, nothing is said about them.
        val isKnown = waiting != null || form.removesData
        return listOfNotNull(
            PageBlock.Body(AccountText.deletes(email)),
            PageBlock.Bullets(AccountText.DELETION_STEPS + if (isKnown) listOf(AccountText.localTasks(form.removesData)) else emptyList()),
            when (form.unfinished) {
                UnfinishedWork.RESTORE -> PageBlock.Body(AccountText.RESTORE_ENDS)
                UnfinishedWork.SETUP -> PageBlock.Body(AccountText.SETUP_ENDS)
                null -> null
            },
            if (form.removesData) beforeDeletion(form, waiting) else null,
        )
    }

    private fun beforeDeletion(form: AccountForm, waiting: WaitingChanges?): PageBlock {
        val isFree = form.progress == null && !isExporting
        // The page says what happens to a restore.
        val lost = waiting?.takeUnless { it.copy(restoreId = null).isEmpty }
        return PageBlock.BeforeDeletion(
            text = when {
                waiting == null -> null
                lost == null -> AccountText.ONLY_COPY.takeIf { form.unfinished == null }
                else -> AccountText.WOULD_BE_LOST
            },
            lost = lost,
            isSaving = form.progress == AccountProgress.SAVING_CHANGES,
            problem = savingProblem?.text?.takeIf { lost?.isSynced == false },
            actions = listOfNotNull(export?.action(isFree)),
            export = export?.phase,
        )
    }

    private val isExporting: Boolean get() = export?.isRunning == true

    private fun proof(form: AccountForm, email: String?, isIdle: Boolean): List<PageBlock> {
        fun way(way: DeletionWay, label: String) =
            if (form.way == way) null else PageAction(label, isIdle) { accounts.chooseDeletionWay(way) }
        val isEnteringCode = form.way == DeletionWay.CODE && form.isCodeSent
        return listOfNotNull(
            PageBlock.Body(AccountText.proveDeletion(email)),
            when (form.way) {
                DeletionWay.PASSWORD -> PageBlock.PasswordField
                DeletionWay.CODE ->
                    PageBlock.Body(if (form.isCodeSent) AccountText.deletionCodeSent(email) else AccountText.deletionCode(email))
                DeletionWay.GOOGLE -> PageBlock.Body(AccountText.DELETE_WITH_GOOGLE_BODY)
            },
            PageBlock.CodeField.takeIf { isEnteringCode },
            PageBlock.Links(
                listOfNotNull(
                    if (isEnteringCode) PageAction(AccountText.REQUEST_NEW_CODE, form.canSend, onClick = accounts::requestNewCode) else null,
                    way(DeletionWay.PASSWORD, AccountText.USE_PASSWORD),
                    way(DeletionWay.CODE, AccountText.USE_CODE),
                    way(DeletionWay.GOOGLE, AccountText.USE_GOOGLE),
                ),
            ),
        )
    }

    /** The buttons at the bottom, the one that goes on last. */
    fun footer(form: AccountForm): List<PageAction> {
        val isIdle = form.progress == null
        fun primary(label: String, isEnabled: Boolean, onClick: () -> Unit) = PageAction(label, isEnabled, PageAction.Style.PRIMARY, onClick = onClick)
        return when (form.page) {
            AccountPage.WELCOME, AccountPage.ACCOUNT, AccountPage.METHODS, AccountPage.DELETED -> emptyList()
            AccountPage.REGISTER, AccountPage.CODE, AccountPage.SIGN_IN, AccountPage.FORGOT, AccountPage.NEW_PASSWORD,
            AccountPage.NAME, AccountPage.CHANGE_PASSWORD, AccountPage.DELETE_PROOF,
            -> listOf(primary(AccountText.submit(form), form.canSend, accounts::submit))
            AccountPage.ADD_GOOGLE -> listOf(googleAction(form, isEnabled = true, accounts::submit))
            AccountPage.DELETION -> listOf(
                PageAction(AccountText.NOT_NOW, isIdle, onClick = accounts::back),
                primary(AccountText.CANCEL_DELETION, form.canSend, accounts::cancelDeletion),
            )
            AccountPage.DEVICES -> listOfNotNull(
                if (form.otherDevices != null || form.alert == null) null
                else primary(AccountText.TRY_AGAIN, form.canSend, accounts::checkDevices),
            )
            AccountPage.DELETE -> listOf(
                PageAction(AccountText.CANCEL, canGoBack(form), onClick = accounts::back),
                primary(
                    if (hasNotCounted(form)) AccountText.TRY_AGAIN else AccountText.CONTINUE,
                    isIdle && !isExporting && (form.waiting != null || hasNotCounted(form)),
                ) { accounts.goTo(AccountPage.DELETE_PROOF) },
            )
        }
    }

    /** Back, also the system's. "Before you delete" shows how its export went first. */
    fun canGoBack(form: AccountForm): Boolean =
        form.progress?.isBinding != true && !(form.page == AccountPage.DELETE && form.removesData && export?.mustWait == true)

    /** What waits could not be read. Going on then counts it again. */
    private fun hasNotCounted(form: AccountForm) = form.waiting == null && form.alert == AccountAlert.UNEXPECTED

    /** What runs, above the page. What is saved before a deletion shows where it is counted. */
    fun progress(form: AccountForm): String? =
        form.progress?.takeUnless { form.page == AccountPage.DELETE && it == AccountProgress.SAVING_CHANGES }?.let(AccountText::progress)
}
