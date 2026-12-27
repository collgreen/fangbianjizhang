package com.example.fangbianjizhang.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 历史表由对应版本的实体导出，测试真实 SQLite 迁移和 Room 的 schema 校验。 */
class LedgerMigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun fromVersionOne() = verifyMigration(1)
    @Test fun fromVersionTwo() = verifyMigration(2)
    @Test fun fromVersionThree() = verifyMigration(3)
    @Test fun fromVersionFour() = verifyMigration(4)
    @Test fun fromVersionFive() = verifyMigration(5)

    private fun verifyMigration(version: Int) {
        val name = "migration-test-$version"
        helper.createDatabase(name, version).use { db ->
            db.execSQL("""INSERT INTO accounts
                (id,name,type,sub_type,balance,used_amount,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                VALUES (1,'现金','FUND','BANK_CARD',8700,NULL,'',0,1,0,1,1),
                       (2,'信用卡','CREDIT','CREDIT_CARD',0,3000,'',1,1,0,1,1)""")
            // 已经手工对账，不应再按活跃的还款或已删除的消费、收入二次订正。
            db.execSQL("""INSERT INTO accounts
                (id,name,type,sub_type,balance,total_loan,already_paid,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                VALUES (3,'房贷','LOAN','MORTGAGE',0,900000,45678,'',2,1,0,1,50),
                       (4,'投资','INVESTMENT','STOCK',-321,NULL,NULL,'',3,1,0,1,50),
                       (5,'备用卡','CREDIT','CREDIT_CARD',0,NULL,NULL,'',4,1,0,1,50)""")
            if (version >= 2) db.execSQL("UPDATE accounts SET installment_amount=1200 WHERE id=2")
            db.execSQL("""INSERT INTO transactions
                (type,amount,account_id,target_account_id,fee,transaction_date,is_deleted,created_at,updated_at)
                VALUES ('TRANSFER',1300,1,2,0,1,0,1,1),
                       ('TRANSFER',8300,1,3,0,2,0,2,2),
                       ('EXPENSE',5500,2,NULL,0,3,1,3,3),
                       ('INCOME',9900,3,NULL,0,4,1,4,4)""")
            if (version == 5) {
                db.execSQL("INSERT INTO calibrations VALUES (8,1,'balance',8000,8700,20,'核对')")
                db.execSQL("INSERT INTO schedule_cutoffs VALUES (2,12345)")
                db.execSQL("""INSERT INTO transactions
                    (id,type,amount,account_id,fee,transaction_date,is_deleted,created_at,updated_at,calibration_id,loan_parent_id)
                    VALUES (5,'LOAN_BORROW',400,1,0,30,0,30,30,8,NULL), (6,'LOAN_LEND',100,1,0,40,0,40,40,8,5)""")
            }
            // 即使旧迁移尝试写回相同数值，也要让测试失败。
            db.execSQL("""CREATE TRIGGER forbid_account_rewrite BEFORE UPDATE ON accounts
                BEGIN SELECT RAISE(ABORT, 'upgrade must not change calibrated accounts'); END""")
            if (version >= 4) db.execSQL("INSERT INTO budgets (year_month,amount,created_at,updated_at) VALUES ('2026-01',15000,2,2)")
            else db.execSQL("""INSERT INTO budgets (year_month,amount,created_at,updated_at)
                VALUES ('2026-01',12000,1,1),('2026-01',15000,2,2)""")
        }
        helper.runMigrationsAndValidate(name, 6, true, AppDatabase.MIGRATION_1_2,
            AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5,
            AppDatabase.MIGRATION_5_6).use { db ->
            db.query("SELECT * FROM net_asset_snapshots").use { assertEquals(0, it.count) }
            db.query("SELECT * FROM calibrations").use { assertEquals(if (version == 5) 1 else 0, it.count) }
            if (version == 5) {
                db.query("""SELECT c.before_value,c.after_value,c.reason,s.protected_through,t.loan_parent_id FROM transactions t
                    JOIN calibrations c ON c.id=t.calibration_id JOIN schedule_cutoffs s ON s.template_id=2 WHERE t.id=6""").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(8000, it.getInt(0))
                    assertEquals(8700, it.getInt(1))
                    assertEquals("核对", it.getString(2))
                    assertEquals(12345, it.getInt(3))
                    assertEquals(5, it.getInt(4))
                }
            }
            db.query("SELECT balance,used_amount,installment_amount,total_loan,already_paid FROM accounts ORDER BY id").use {
                assertTrue(it.moveToFirst())
                assertEquals(8700, it.getInt(0))
                assertTrue(it.moveToNext())
                assertEquals(3000, it.getInt(1))
                if (version == 1) assertTrue(it.isNull(2)) else assertEquals(1200, it.getInt(2))
                assertTrue(it.moveToNext())
                assertEquals(900000, it.getInt(3))
                assertEquals(45678, it.getInt(4))
                assertTrue(it.moveToNext())
                assertEquals(-321, it.getInt(0))
                assertTrue(it.moveToNext())
                assertTrue(it.isNull(1) && it.isNull(2))
            }
            db.query("SELECT amount,used_part,installment_part FROM transactions ORDER BY id").use {
                assertTrue(it.moveToFirst())
                assertEquals(1300, it.getInt(0))
                assertTrue(it.isNull(1) && it.isNull(2))
            }
            db.query("SELECT amount FROM budgets").use {
                assertEquals(1, it.count)
                assertTrue(it.moveToFirst())
                assertEquals(15000, it.getInt(0))
            }
        }
    }
}
