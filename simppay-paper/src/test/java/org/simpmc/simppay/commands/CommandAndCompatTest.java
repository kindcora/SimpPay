package org.simpmc.simppay.commands;

import org.junit.jupiter.api.Test;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.commands.root.NaptheNhanhCommand;
import org.simpmc.simppay.commands.root.admin.SimpPayAdminCommand;
import org.simpmc.simppay.util.ItemMetaUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CommandAndCompatTest {

    @Test
    void bankingTabCompleteSuggestsGuiModesCancelAndAmounts() {
        List<String> all = BankingCommand.suggest(new String[]{""});
        assertTrue(all.contains("menu"));
        assertTrue(all.contains("dialog"));
        assertTrue(all.contains("goi"));
        assertTrue(all.contains("pass"));
        assertTrue(all.contains("top"));
        assertTrue(all.contains("code"));
        assertTrue(all.contains("gift"));
        assertTrue(all.contains("claim"));
        assertTrue(all.contains("cancel"));
        assertTrue(all.contains("help"));
        assertTrue(all.contains("50000"));
        assertTrue(all.contains("100000"));

        assertEquals(List.of("cancel"), BankingCommand.suggest(new String[]{"ca"}));
        assertEquals(List.of("claim"), BankingCommand.suggest(new String[]{"cl"}));
        assertEquals(List.of("gift"), BankingCommand.suggest(new String[]{"gi"}));
        assertEquals(List.of("help"), BankingCommand.suggest(new String[]{"he"}));
        assertEquals(List.of("pass"), BankingCommand.suggest(new String[]{"pa"}));
        assertEquals(List.of("top"), BankingCommand.suggest(new String[]{"to"}));
        assertEquals(List.of("dialog"), BankingCommand.suggest(new String[]{"di"}));
        assertEquals(List.of("menu"), BankingCommand.suggest(new String[]{"me"}));
        assertEquals(List.of("goi"), BankingCommand.suggest(new String[]{"go"}));
        assertEquals(List.of("code"), BankingCommand.suggest(new String[]{"co"}));
        assertTrue(BankingCommand.suggest(new String[]{"50000", ""}).isEmpty());

        List<String> custom = BankingCommand.suggest(new String[]{""}, List.of(25000L, 150000L));
        assertEquals(List.of("menu", "dialog", "goi", "pass", "top", "code", "gift", "claim", "cancel", "help", "25000", "150000"), custom);
    }

    @Test
    void naptheNhanhTabCompleteSuggestsCardPricesAndTelcos() {
        assertTrue(NaptheNhanhCommand.suggest(new String[]{"123"}).isEmpty());
        assertTrue(NaptheNhanhCommand.suggest(new String[]{"123", "456"}).isEmpty());

        List<String> prices = NaptheNhanhCommand.suggest(new String[]{"123", "456", "10"});
        assertTrue(prices.contains("10000"));
        assertTrue(prices.contains("100000"));
        assertTrue(prices.contains("1000000"));

        List<String> telcos = NaptheNhanhCommand.suggest(new String[]{"123", "456", "50000", "vi"});
        assertTrue(telcos.stream().anyMatch(s -> s.equalsIgnoreCase("VIETTEL")));
        assertTrue(telcos.stream().anyMatch(s -> s.equalsIgnoreCase("VINAPHONE")));
    }

    @Test
    void adminTabCompleteSuggestsSubcommandsPlayersAndFlags() {
        List<String> subs = SimpPayAdminCommand.suggest(new String[]{"re"}, List.of("Alice", "Bob"));
        assertTrue(subs.contains("reload"));
        assertTrue(subs.contains("reconcile"));
        assertTrue(subs.contains("reloadservermilestone"));
        assertTrue(subs.contains("reloadplayermilestone"));

        List<String> allSubs = SimpPayAdminCommand.suggest(new String[]{""}, List.of("Alice", "Bob"));
        assertTrue(allSubs.contains("help"));
        assertTrue(allSubs.contains("stats"));
        assertTrue(allSubs.contains("export"));
        assertTrue(allSubs.contains("creator"));
        assertTrue(allSubs.contains("migrateuuid"));

        assertEquals(List.of("Alice"), SimpPayAdminCommand.suggest(new String[]{"deleteplayer", "al"}, List.of("Alice", "Bob")));
        assertEquals(List.of("Alice"), SimpPayAdminCommand.suggest(new String[]{"migrateuuid", "al"}, List.of("Alice", "Bob")));
        assertEquals(List.of("Bob"), SimpPayAdminCommand.suggest(new String[]{"migrateuuid", "Alice", "b"}, List.of("Alice", "Bob")));
        assertEquals(List.of("Bob"), SimpPayAdminCommand.suggest(new String[]{"lichsu", "b"}, List.of("Alice", "Bob")));
        assertEquals(List.of("Alice"), SimpPayAdminCommand.suggest(new String[]{"reconcile", "SP0001", "al"}, List.of("Alice", "Bob")));
        assertEquals(List.of("Alice"), SimpPayAdminCommand.suggest(new String[]{"fakebank", "50000", "al"}, List.of("Alice", "Bob")));
        assertTrue(SimpPayAdminCommand.suggest(new String[]{"export", "t"}, List.of()).contains("today"));
        assertTrue(SimpPayAdminCommand.suggest(new String[]{"stats", "d"}, List.of()).contains("dialog"));
        assertEquals(List.of("true"), SimpPayAdminCommand.suggest(new String[]{"fakecard", "t"}, List.of("Alice")));
        assertTrue(SimpPayAdminCommand.suggest(new String[]{"fakebank", "10"}, List.of()).contains("10000"));
    }

    @Test
    void itemMetaUtilsTranslatesLegacyColorCodesWithoutDeprecatedChatColor() {
        assertEquals("§aHello §lWorld &z", ItemMetaUtils.translateAmpersandColors("&aHello &LWorld &z"));
        assertEquals(List.of("§cLine 1", "§2Line 2"), ItemMetaUtils.colorizeLore(List.of("&cLine 1", "&2Line 2")));
        assertTrue(ItemMetaUtils.colorizeLore(null).isEmpty());
    }
}
