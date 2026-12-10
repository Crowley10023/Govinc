package com.govinc.macro.model;

import com.govinc.user.User;
import jakarta.persistence.*;

/**
 * A macro the user knows from the "Customise" dialog of the landing page. {@code selected} rows form the user's list
 * in {@code position} order; unselected rows only remember that the user has seen the macro (so that later macros can
 * be reported as new). A user without any row has not customised the list and gets all visible macros by name.
 */
@Entity
@Table(name = "user_landing_macros",
        uniqueConstraints = @UniqueConstraint(name = "uk_user_landing_macro", columnNames = {"user_id", "macro_id"}))
public class UserLandingMacro {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(optional = false)
    @JoinColumn(name = "macro_id")
    private Macro macro;

    @Column(name = "list_position", nullable = false)
    private int position;

    @Column(nullable = false)
    private boolean selected = true;

    public UserLandingMacro() { }

    public UserLandingMacro(User user, Macro macro, int position, boolean selected) {
        this.user = user;
        this.macro = macro;
        this.position = position;
        this.selected = selected;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    public Macro getMacro() { return macro; }
    public void setMacro(Macro macro) { this.macro = macro; }

    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = position; }

    public boolean isSelected() { return selected; }
    public void setSelected(boolean selected) { this.selected = selected; }
}
