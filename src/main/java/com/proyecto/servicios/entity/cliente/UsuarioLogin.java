package com.proyecto.servicios.entity.cliente;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "usuarios_login")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsuarioLogin {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_usuario")
    private Long idUsuario;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_cliente")
    private Cliente cliente;

    @Column(name = "username")
    private String username;

    @Column(name = "password_hash")
    private String passwordHash;

    // Almacena el vector/firma de embedding facial de MediaPipe (ej. JSON string de arreglo float)
    @Column(name = "biometrico_facial_embedding")
    private String biometricoFacialEmbedding;

    // Clave secreta Base32 confirmada para Google Authenticator (TOTP RFC 6238)
    @Column(name = "totp_secret")
    private String totpSecret;

    // Clave secreta Base32 temporal mientras el titular escanea el QR y confirma con 6 dígitos
    @Column(name = "totp_pending_secret")
    private String totpPendingSecret;

    @Builder.Default
    @Column(name = "totp_habilitado")
    private Boolean totpHabilitado = false;

    @Column(name = "totp_fecha_activacion")
    private LocalDateTime totpFechaActivacion;

    @Builder.Default
    @Column(name = "activo")
    private Boolean activo = true;

    @Column(name = "fecha_creacion")
    private LocalDateTime fechaCreacion;

    @Column(name = "fecha_actualizacion")
    private LocalDateTime fechaActualizacion;

    @Builder.Default
    @OneToMany(mappedBy = "usuario", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<SesionLogin> sesiones = new ArrayList<>();

    @PrePersist
    public void prePersist() {
        this.fechaCreacion = LocalDateTime.now();
        this.fechaActualizacion = LocalDateTime.now();
        if (this.activo == null) {
            this.activo = true;
        }
        if (this.totpHabilitado == null) {
            this.totpHabilitado = false;
        }
    }

    @PreUpdate
    public void preUpdate() {
        this.fechaActualizacion = LocalDateTime.now();
    }
}
